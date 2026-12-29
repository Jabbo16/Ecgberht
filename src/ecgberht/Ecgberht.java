package ecgberht;
import ecgberht.brain.*;

import bwem.BWEM;
import bwem.Base;
import cameraModule.CameraModule;
import ecgberht.Agents.DropShipAgent;
import ecgberht.Agents.VesselAgent;
import ecgberht.Agents.VultureAgent;
import ecgberht.Agents.WraithAgent;
import ecgberht.BehaviourTrees.AddonBuild.*;
import ecgberht.BehaviourTrees.Build.*;
import ecgberht.BehaviourTrees.tech.buildingLot.CheckBuildingsLot;
import ecgberht.BehaviourTrees.tech.buildingLot.ChooseBlotWorker;
import ecgberht.BehaviourTrees.tech.buildingLot.ChooseBuildingLot;
import ecgberht.BehaviourTrees.tech.buildingLot.FinishBuilding;
import ecgberht.BehaviourTrees.mil.defense.CheckPerimeter;
import ecgberht.BehaviourTrees.mil.defense.ChooseDefensePosition;
import ecgberht.BehaviourTrees.mil.defense.SendDefenders;
import ecgberht.BehaviourTrees.Harass.*;
import ecgberht.BehaviourTrees.IslandExpansion.*;
import ecgberht.BehaviourTrees.Recollection.CollectGas;
import ecgberht.BehaviourTrees.Recollection.CollectMineral;
import ecgberht.BehaviourTrees.Recollection.FreeWorker;
import ecgberht.BehaviourTrees.Repair.CheckBuildingFlames;
import ecgberht.BehaviourTrees.Repair.ChooseRepairer;
import ecgberht.BehaviourTrees.Repair.Repair;
import ecgberht.BehaviourTrees.Scanner.CheckScan;
import ecgberht.BehaviourTrees.Scanner.Scan;
import ecgberht.BehaviourTrees.Scouting.*;
import ecgberht.BehaviourTrees.Training.*;
import ecgberht.BehaviourTrees.Upgrade.*;
import ecgberht.CherryVis.CherryVisDumper;
import ecgberht.Strategies.BioMech;
import ecgberht.Strategies.BioMechFE;
import ecgberht.Strategies.FullBio;
import ecgberht.Strategies.FullBioFE;
import ecgberht.Strategies.FullMech;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainTree;
import ecgberht.brain.BrainSelector;
import ecgberht.brain.BrainSequence;
import bwapi.*;

import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.TreeSet;

public class Ecgberht extends DefaultBWListener {

    private static Game bw;
    private static BWClient client;
    private static GameState gs;
    private static BrainTree urgentAddonTree;
    private static BrainTree addonBuildTree;
    private static BrainTree urgentBuildTree;
    private static BrainTree macroBuildTree;
    private static BrainTree trainTree;
    private static BrainTree urgentUpgradeTree;
    private static BrainTree upgradeTree;
    private static BrainTree botherTree;
    private static BrainTree buildingLotTree;
    private static BrainTree collectTree;
    private static BrainTree defenseTree;
    private static BrainTree repairTree;
    private static BrainTree scannerTree;
    private static BrainTree scoutingTree;
    private static BrainTree islandTree;
    private static BrainTree mainTree;
    private boolean first = false;
    private Player self;
    private BWEM bwem = null;
    private DebugManager debugManager = null;
    private CameraModule skycladObserver = null;
    private CherryVisDumper cherryVisDumper;
    private int maxFramesLimit = -1;

    private org.bk.ass.path.Result path;

    public static void main(String[] args) {
        new Ecgberht().run();
    }

    public static Game getGame() {
        return bw;
    }

    public static GameState getGs() {
        return gs;
    }

    public static boolean shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
            String stratName,
            Race enemyRace,
            int frameCount,
            boolean enemyHasForge,
            int enemyPhotonCannons) {
        if (!"ProxyEightRax".equals(stratName) || enemyRace != Race.Protoss) return false;
        if (frameCount > 24 * 60 * 5) return false;
        return (enemyHasForge && enemyPhotonCannons >= 1) || enemyPhotonCannons >= 2;
    }

    static void transition() {
        initTrainTree();
        initBuildTree();
        initUpgradeTree();
        initAddonBuildTree();
        initMainTree();
        //gs.scipio.updateStrat();
    }

    private static void initMainTree() {
        BrainActionLambda strategyTransitions = new BrainActionLambda("Strategy Transitions", () -> {
            if (gs.frameCount == 1500) gs.sendCustomMessage();
            if (gs.frameCount == 2300) gs.sendRandomMessage();
            if (gs.frameCount == 1000 && bw.mapHash().equals("69a3b6a5a3d4120e47408defd3ca44c954997948")) {
                Util.sendText("RIP"); // Hitchhiker
                gs.getGame().leaveGame();
            }
            if (gs.frameCount == 24 * 60 * 14 && gs.enemyRace == Race.Terran && gs.getStrat().techToResearch.contains(TechType.Stim_Packs) && !gs.getStrat().trainUnits.contains(UnitType.Terran_Siege_Tank_Tank_Mode)) {
                gs.setStrat(new FullMech());
                transition();
            }
            if (gs.getStrat() != null && "ProxyEightRax".equals(gs.getStrat().name)
                    && gs.enemyRace == Race.Protoss && gs.frameCount <= 24 * 60 * 5) {
                boolean enemyHasForge = false;
                int enemyCannons = 0;
                for (UnitInfo e : gs.unitStorage.getEnemyUnits().values()) {
                    if (e == null || e.unitType == null) continue;
                    if (e.unitType == UnitType.Protoss_Forge) enemyHasForge = true;
                    else if (e.unitType == UnitType.Protoss_Photon_Cannon) enemyCannons++;
                }
                if (shouldTransitionProxyEightRaxToFullMechVsForgeCannons(
                        gs.getStrat().name, gs.enemyRace, gs.frameCount, enemyHasForge, enemyCannons)) {
                    Util.sendText("Transitioning from ProxyEightRax to FullMech vs Forge/Cannons");
                    gs.setStrat(new FullMech());
                    gs.openingFinished = true;
                    List<UnitInfo> workersToDelete = new ArrayList<>();
                    for (UnitInfo u : gs.mil.myArmy) {
                        if (!u.unitType.isWorker()) continue;
                        workersToDelete.add(u);
                    }
                    gs.mil.myArmy.removeAll(workersToDelete);
                    workersToDelete.forEach(u -> gs.workerIdle.add(u.unit));
                    transition();
                }
            }
            if (gs.getStrat().proxy) {
                int enemyStaticDef = 0;
                boolean enemyCompletedTier2 = false;
                for (UnitInfo e : gs.unitStorage.getEnemyUnits().values()) {
                    if (e == null || e.unitType == null) continue;
                    if (e.completed && (e.unitType == UnitType.Zerg_Sunken_Colony
                            || e.unitType == UnitType.Protoss_Photon_Cannon
                            || e.unitType == UnitType.Terran_Bunker)) {
                        enemyStaticDef++;
                    }
                    if ((e.completed && (e.unitType == UnitType.Zerg_Lair
                            || e.unitType == UnitType.Zerg_Spire
                            || e.unitType == UnitType.Zerg_Hydralisk_Den
                            || e.unitType == UnitType.Protoss_Robotics_Facility
                            || e.unitType == UnitType.Protoss_Stargate
                            || e.unitType == UnitType.Terran_Factory))
                            || e.unitType == UnitType.Zerg_Mutalisk
                            || e.unitType == UnitType.Zerg_Lurker
                            || e.unitType == UnitType.Protoss_Reaver
                            || e.unitType == UnitType.Terran_Vulture
                            || e.unitType == UnitType.Terran_Siege_Tank_Tank_Mode) {
                        enemyCompletedTier2 = true;
                    }
                }
                List<Base> enemyBases = gs.getConfirmedEnemyBases(false);
                int unitsNearEnemyBase = 0;
                if (!enemyBases.isEmpty()) {
                    for (UnitInfo ally : gs.mil.myArmy) {
                        if (ally == null || ally.unit == null || !ally.unit.exists()) continue;
                        Position aPos = ally.unit.getPosition();
                        for (Base eb : enemyBases) {
                            if (eb != null && aPos.getApproxDistance(eb.getCenter()) <= 650.0) {
                                unitsNearEnemyBase++;
                                break;
                            }
                        }
                    }
                }
                boolean pressuringEnemyBase = unitsNearEnemyBase >= 2;
                int myProxyArmy = gs.getArmySize();
                int estEnemyArmy = gs.macro.estimateEnemyArmySize(gs);
                if (StrategyManager.shouldExitProxyEarly(
                        gs.frameCount, enemyStaticDef, enemyCompletedTier2,
                        pressuringEnemyBase, myProxyArmy, estEnemyArmy)) {
                    gs.scipio.chooseProxyTransition();
                    List<UnitInfo> workersToDelete = new ArrayList<>();
                    for (UnitInfo u : gs.mil.myArmy) {
                        if (!u.unitType.isWorker()) continue;
                        workersToDelete.add(u);
                    }
                    gs.mil.myArmy.removeAll(workersToDelete);
                    workersToDelete.forEach(u -> gs.workerIdle.add(u.unit));
                    transition();
                }
            }
            if (bw.mapHash().equals("6f5295624a7e3887470f3f2e14727b1411321a67") && 
                    gs.getStrat().name.equals("PlasmaWraithHell") && gs.frameCount == 24 * 700) {
                FullBio b = new FullBio();
                b.buildUnits.remove(UnitType.Terran_Bunker);
                gs.setStrat(b);
                gs.maxWraiths = 5;
                transition();
            }
            if (bw.mapHash().equals("83320e505f35c65324e93510ce2eafbaa71c9aa1") && 
                    !gs.getStrat().trainUnits.contains(UnitType.Terran_Wraith) && gs.frameCount == 24 * 900) {
                gs.getStrat().trainUnits.add(UnitType.Terran_Wraith);
                gs.maxWraiths = 999;
                transition();
            }
            if (gs.getStrat().name.equals("TwoPortWraith") && Util.countBuildingAll(UnitType.Terran_Command_Center) > 1 && gs.mil.wraithsTrained >= 4) {
                if (gs.enemyRace == Race.Zerg) {
                    if (IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker)) gs.setStrat(new BioMechFE());
                    else gs.setStrat(new FullBioFE());
                    if (gs.proxyBuilding != null) gs.getStrat().trainUnits.add(UnitType.Terran_Vulture);
                } else if (gs.enemyRace == Race.Terran) gs.setStrat(new FullMech());
                gs.getStrat().armyForAttack += 5;
                transition();
            }
            if (gs.getStrat().name.equals("VultureRush") && Util.countBuildingAll(UnitType.Terran_Command_Center) > 1) {
                gs.setStrat(new FullMech());
                if (gs.naturalChoke != null) gs.mil.defendPosition = gs.naturalChoke.getCenter().toPosition();
                transition();
            }
            if ((gs.getStrat().name.equals("TheNitekat") || gs.getStrat().name.equals("JoyORush")) && gs.CCs.size() > 1) {
                gs.setStrat(new FullMech());
                if (gs.naturalChoke != null) gs.mil.defendPosition = gs.naturalChoke.getCenter().toPosition();
                transition();
            }
            // Never stay in pure FullBio/FullBioFE into midgame TvP: transition to BioMechFE once on 2+ CCs or 06:00
            if (gs.enemyRace == Race.Protoss
                    && (gs.getStrat().name.equals("FullBio") || gs.getStrat().name.equals("FullBioFE"))
                    && (Util.countBuildingAll(UnitType.Terran_Command_Center) >= 2 || gs.frameCount >= 24 * 60 * 6)) {
                Util.sendText("Transitioning from " + gs.getStrat().name + " to BioMechFE vs Protoss");
                gs.setStrat(new BioMechFE());
                transition();
            }
            if (!gs.openingFinished && gs.getStrat() != null && gs.getStrat().getOpeningPlan() != null) {
                ecgberht.Openings.OpeningPlan plan = gs.getStrat().getOpeningPlan();
                ecgberht.Openings.OpeningSnapshot snap = gs.buildOpeningSnapshot();
                if (ecgberht.Openings.OpeningExecutor.shouldAbortOpening(plan, snap)) {
                    gs.openingFinished = true;
                    IntelligenceAgency.cleanupAbortedNaturalCommandCenter();
                    Strategy pivot = gs.enemyRace == Race.Zerg ? new FullBio() : new BioMech();
                    pivot.bunker = true;
                    Util.sendText("Aborting opening " + gs.getStrat().name + " to " + pivot.name + " due to pressure");
                    gs.setStrat(pivot);
                    transition();
                } else if (ecgberht.Openings.OpeningExecutor.isOpeningComplete(plan, snap)) {
                    gs.openingFinished = true;
                    String targetName = gs.getStrat().getMidgameTransitionName(gs.enemyRace);
                    if (targetName != null && !targetName.equals(gs.getStrat().name)) {
                        boolean enemyLurker = gs.enemyRace == Race.Zerg && (
                                IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush
                                || IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg)
                                || (IntelligenceAgency.enemyHasType(UnitType.Zerg_Lair)
                                        && IntelligenceAgency.enemyHasType(UnitType.Zerg_Hydralisk_Den)));
                        if (enemyLurker) targetName = "BioMechFE";
                        Strategy next = gs.scipio.createMidgameStrategy(targetName);
                        if (next != null) {
                            // The early bio seen during the opening arrives after it
                            if (IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.BioPush) next.bunker = true;
                            Util.sendText("Opening " + gs.getStrat().name + " complete, transitioning to " + next.name);
                            gs.setStrat(next);
                            transition();
                        }
                    }
                }
            }
            boolean enemyLurkerTech = IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.LurkerRush
                    || IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg)
                    || (IntelligenceAgency.enemyHasType(UnitType.Zerg_Lair)
                            && IntelligenceAgency.enemyHasType(UnitType.Zerg_Hydralisk_Den));
            if (StrategyManager.shouldTransitionBioToBioMechForLurkers(
                    gs.getStrat().name,
                    gs.enemyRace,
                    enemyLurkerTech,
                    Util.countBuildingAll(UnitType.Terran_Academy),
                    Util.countBuildingAll(UnitType.Terran_Barracks))) {
                String target = StrategyManager.chooseLurkerTransitionTarget(
                        gs.getStrat().name, Util.getNumberCCs(), gs.frameCount);
                Strategy next = "BioMechFE".equals(target) ? new BioMechFE() : new BioMech();
                gs.openingFinished = true;
                Util.sendText("Transitioning to " + next.name + " vs Lurkers");
                gs.setStrat(next);
                transition();
            }
            if (gs.getStrat().trainUnits.contains(UnitType.Terran_Wraith)
                    && !gs.getStrat().techToResearch.contains(TechType.Cloaking_Field)
                    && ecgberht.BehaviourTrees.Upgrade.ChooseWraithCloak.shouldResearchCloakingField(
                            gs.getStrat().name,
                            Util.countUnitTypeSelf(UnitType.Terran_Wraith),
                            gs.mil.wraithsTrained,
                            !gs.islandBases.isEmpty())) {
                gs.getStrat().techToResearch.add(TechType.Cloaking_Field);
                transition();
            }
            if (gs.getStrat().trainUnits.contains(UnitType.Terran_Vulture) && !gs.getStrat().techToResearch.contains(TechType.Spider_Mines)) {
                gs.getStrat().techToResearch.add(TechType.Spider_Mines);
                gs.getStrat().upgradesToResearch.add(UpgradeType.Ion_Thrusters);
                transition();
            }
            return BrainStatus.SUCCESS;
        });

        BrainActionLambda preFrameUpdates = new BrainActionLambda("Pre-Frame Updates", () -> {
            gs.macro.invalidateCache();
            gs.chosenToBuild = UnitType.None;
            gs.cancelDyingThings();
            if (gs.threatMap != null) gs.threatMap.updateIfNeeded(gs);
            gs.wizard.onFrameSpellManager();
            IntelligenceAgency.onFrame();
            gs.sim.onFrameSim();
            gs.vespeneManager(); 
            gs.sqManager.updateBunkers();
            gs.checkDisrupter();
            return BrainStatus.SUCCESS;
        });

        BrainActionLambda postFrameUpdates = new BrainActionLambda("Post-Frame Updates", () -> {
            if (gs.getStrat().name.equals("ProxyBBS")) gs.checkWorkerMilitia(2);
            else if (gs.getStrat().name.equals("ProxyEightRax")) gs.checkWorkerMilitia(1);
            defenseTree.getRootNode().evaluate();
            gs.updateAttack();
            gs.runAgents();
            gs.sqManager.updateSquadOrderAndMicro();
            gs.checkMainEnemyBase();
            if (gs.frameCount > 10 && gs.frameCount % 5 == 0) gs.mineralLocking();
            gs.scipio.syncUnitTech();
            return BrainStatus.SUCCESS;
        });

        BrainParallel rootParallel = new BrainParallel("Main AI Loop", 0,
            strategyTransitions,
            preFrameUpdates,
            buildingLotTree.getRootNode(),
            repairTree.getRootNode(),
            collectTree.getRootNode(),
            urgentBuildTree.getRootNode(),
            urgentUpgradeTree.getRootNode(),
            urgentAddonTree.getRootNode(),
            trainTree.getRootNode(),
            islandTree.getRootNode(),
            macroBuildTree.getRootNode(),
            addonBuildTree.getRootNode(),
            upgradeTree.getRootNode(),
            scoutingTree.getRootNode(),
            botherTree.getRootNode(),
            scannerTree.getRootNode(),
            postFrameUpdates
        );
        mainTree = new BrainTree("Main AI Tree");
        mainTree.addSubNode(rootParallel);
    }

    private static void initTrainTree() {
        ChooseSituationalUnit cSU = new ChooseSituationalUnit("Choose situational unit", gs);
        ChooseNothingTrain cNT = new ChooseNothingTrain("Choose Nothing To Train", gs);
        ChooseSCV cSCV = new ChooseSCV("Choose SCV", gs);
        ChooseFireBat cFir = new ChooseFireBat("Choose Firebat", gs);
        ChooseMarine cMar = new ChooseMarine("Choose Marine", gs);
        ChooseMedic cMed = new ChooseMedic("Choose Medic", gs);
        ChooseTank cTan = new ChooseTank("Choose Tank", gs);
        ChooseVulture cVul = new ChooseVulture("Choose vulture", gs);
        ChooseGoliath cGol = new ChooseGoliath("Choose Goliath", gs);
        ChooseWraith cWra = new ChooseWraith("Choose Wraith", gs);
        CheckResourcesUnit cr = new CheckResourcesUnit("Check Cash", gs);
        TrainUnit tr = new TrainUnit("Train Unit", gs);
        BrainSelector chooseUnit = new BrainSelector("Choose Recruit", cNT, cSU, cSCV);
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Goliath))
            chooseUnit.addSubNode(new ChooseGoliathAgainstAir("Choose Goliath against air", gs));
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Siege_Tank_Tank_Mode)) chooseUnit.addSubNode(cTan);
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Goliath)) chooseUnit.addSubNode(cGol);
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Vulture)) chooseUnit.addSubNode(cVul);
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Wraith)) chooseUnit.addSubNode(cWra);
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Medic)) chooseUnit.addSubNode(cMed);
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Firebat)) chooseUnit.addSubNode(cFir);
        if (gs.getStrat().trainUnits.contains(UnitType.Terran_Marine)) chooseUnit.addSubNode(cMar);
        BrainSequence train = new BrainSequence("Train", chooseUnit, cr, tr);
        trainTree = new BrainTree("Training Tree");
        trainTree.addSubNode(train);
    }

    private static void initBuildTree() {
        Build b = new Build("Build", gs);
        WorkerWalkBuild wwB = new WorkerWalkBuild("worker walk build", gs);
        CheckMineralWalkGoldRush cMWGR = new CheckMineralWalkGoldRush("Mineral Walk Gold Rush", gs);
        ChooseNothingBuilding cNB = new ChooseNothingBuilding("Choose Nothing", gs);
        ChooseSupply cSup = new ChooseSupply("Choose Supply Depot", gs);
        ChooseBunker cBun = new ChooseBunker("Choose Bunker", gs);

        // Tier 1: Urgent buildings (Supply, Bunker, urgent air/cloak defense, 1-base FE, core 1st opener)
        ChooseExpand cEUrg = new ChooseExpand("Choose Urgent Expansion", gs, true);
        ChooseTurret cTurUrg = new ChooseTurret("Choose Urgent Turret", gs, true);
        ChooseRefinery cRefUrg = new ChooseRefinery("Choose Urgent Refinery", gs, true);
        ChooseAcademy cAcaUrg = new ChooseAcademy("Choose Urgent Academy", gs, true);
        ChooseBay cBayUrg = new ChooseBay("Choose Urgent Bay", gs, true);
        ChooseFactory cFarUrg = new ChooseFactory("Choose Urgent Factory", gs, true);
        ChooseArmory cArmUrg = new ChooseArmory("Choose Urgent Armory", gs, true);
        ChoosePort cPorUrg = new ChoosePort("Choose Urgent Star Port", gs, true);
        ChooseScience cSciUrg = new ChooseScience("Choose Urgent Science Facility", gs, true);
        ChooseBarracks cBarUrg = new ChooseBarracks("Choose Urgent Barracks", gs, true);

        ChooseOpeningBuilding cOpen = new ChooseOpeningBuilding("Choose Opening Building", gs);
        // Without a free place, the selector goes on to the other buildings
        ChoosePosition cpUrg = new ChoosePosition("Choose Position Urgent", gs);
        BrainSelector chooseUrgentBuilding = new BrainSelector("Choose Urgent Building", cSup, cBun, cTurUrg);
        chooseUrgentBuilding.addSubNode(new BrainSequence("Dark Templar Bay", new BrainCondition("First Tank Against Protoss", () -> gs.enemyRace == Race.Protoss
                && gs.countMyUnits(UnitType.Terran_Siege_Tank_Tank_Mode, false) + gs.countMyUnits(UnitType.Terran_Siege_Tank_Siege_Mode, false) > 0), cBayUrg, cpUrg));
        chooseUrgentBuilding.addSubNode(cOpen);
        BrainCondition bayGate = new BrainCondition("Urgent Bay Gate", () -> !gs.isOpeningActive() || IntelligenceAgency.enemyHasAirOrCloakedThreats());
        chooseUrgentBuilding.addSubNode(new BrainSequence("Gated Urgent Bay", bayGate, cBayUrg));
        chooseUrgentBuilding.addSubNode(new BrainSequence("Rush Second Barracks",
                new BrainCondition("Zealot Rush", () -> !gs.isOpeningActive()
                        && IntelligenceAgency.getEnemyStrat() == IntelligenceAgency.EnemyStrats.ZealotRush), cBarUrg));
        BrainSequence expandUrg = new BrainSequence("Urgent Expansion With Base", cEUrg, cpUrg);
        BrainSelector standardUrgentSelector = new BrainSelector("Standard Urgent Selector", expandUrg, cRefUrg, cNB, cAcaUrg);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Factory)) standardUrgentSelector.addSubNode(cFarUrg);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Armory)) standardUrgentSelector.addSubNode(cArmUrg);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Starport)) standardUrgentSelector.addSubNode(cPorUrg);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Science_Facility)) standardUrgentSelector.addSubNode(cSciUrg);
        standardUrgentSelector.addSubNode(cBarUrg);
        chooseUrgentBuilding.addSubNode(new BrainSequence("Standard Urgent Buildings",
                new BrainCondition("No Active Opening", () -> !gs.isOpeningActive()), standardUrgentSelector));

        ChooseWorker cwUrg = new ChooseWorker("Choose Worker Urgent", gs);
        CheckResourcesBuilding crbUrg = new CheckResourcesBuilding("Check Cash Urgent", gs, true);
        Move mUrg = new Move("Move Urgent Building", gs);

        BrainSequence urgentMove;
        if (bw.mapHash().equals("83320e505f35c65324e93510ce2eafbaa71c9aa1"))
            urgentMove = new BrainSequence("UrgentBuildMove", wwB, b, chooseUrgentBuilding, cpUrg, cwUrg, crbUrg, mUrg);
        else if (bw.mapHash().equals("666dd28cd3c85223ebc749a481fc281e58221e4a")) // GoldRush
            urgentMove = new BrainSequence("UrgentBuildMove", cMWGR, b, chooseUrgentBuilding, cpUrg, cwUrg, crbUrg, mUrg);
        else
            urgentMove = new BrainSequence("UrgentBuildMove", b, chooseUrgentBuilding, cpUrg, cwUrg, crbUrg, mUrg);
        urgentBuildTree = new BrainTree("Urgent Building Tree");
        urgentBuildTree.addSubNode(urgentMove);

        // Tier 3: Macro buildings (runs AFTER trainTree; strict cash, never preempts urgent buildings)
        BrainCondition noPendingUrgent = new BrainCondition("No Pending Urgent Building", () -> gs.chosenToBuild == UnitType.None);
        BrainCondition openingDoneForMacro = new BrainCondition("Opening Done For Macro", () -> !gs.isOpeningActive());
        ChooseNothingBuilding cNBMacro = new ChooseNothingBuilding("Choose Nothing Macro", gs);
        ChooseExpand cEMacro = new ChooseExpand("Choose Macro Expansion", gs, false);
        ChooseTurret cTurMacro = new ChooseTurret("Choose Macro Turret", gs, false);
        ChooseRefinery cRefMacro = new ChooseRefinery("Choose Macro Refinery", gs, false);
        ChooseAcademy cAcaMacro = new ChooseAcademy("Choose Macro Academy", gs, false);
        ChooseBay cBayMacro = new ChooseBay("Choose Macro Bay", gs, false);
        ChooseArmory cArm = new ChooseArmory("Choose Armory", gs);
        ChooseFactory cFarMacro = new ChooseFactory("Choose Macro Factory", gs, false);
        ChoosePort cPorMacro = new ChoosePort("Choose Macro Star Port", gs, false);
        ChooseScience cSci = new ChooseScience("Choose Science Facility", gs);
        ChooseBarracks cBarMacro = new ChooseBarracks("Choose Macro Barracks", gs, false);

        ChoosePosition cpMacro = new ChoosePosition("Choose Position Macro", gs);
        BrainSequence expandMacro = new BrainSequence("Macro Expansion With Base", cEMacro, cpMacro);
        BrainSelector chooseMacroBuilding = new BrainSelector("Choose Macro Building", cNBMacro, expandMacro, cTurMacro, cRefMacro);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Academy)) chooseMacroBuilding.addSubNode(cAcaMacro);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Engineering_Bay)) chooseMacroBuilding.addSubNode(cBayMacro);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Armory)) chooseMacroBuilding.addSubNode(cArm);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Factory)) chooseMacroBuilding.addSubNode(cFarMacro);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Starport)) chooseMacroBuilding.addSubNode(cPorMacro);
        if (gs.getStrat().buildUnits.contains(UnitType.Terran_Science_Facility)) chooseMacroBuilding.addSubNode(cSci);
        chooseMacroBuilding.addSubNode(cBarMacro);

        ChooseWorker cwMacro = new ChooseWorker("Choose Worker Macro", gs);
        CheckResourcesBuilding crbMacro = new CheckResourcesBuilding("Check Cash Macro", gs, false);
        Move mMacro = new Move("Move Macro Building", gs);

        BrainSequence macroMove = new BrainSequence("MacroBuildMove", noPendingUrgent, openingDoneForMacro, chooseMacroBuilding, cpMacro, cwMacro, crbMacro, mMacro);
        macroBuildTree = new BrainTree("Macro Building Tree");
        macroBuildTree.addSubNode(macroMove);
    }

    private static void initUpgradeTree() {
        // Tier 1.5: Critical combat tech spikes (Stim Packs, Tank Siege Mode, and U-238 Marine Range after Stim)
        CheckResourcesUpgrade cRUUrg = new CheckResourcesUpgrade("Check Resources Urgent Upgrade", gs);
        ChooseStimUpgrade cSU = new ChooseStimUpgrade("Choose Stimpack upgrade", gs);
        ChooseSiegeMode cSM = new ChooseSiegeMode("Choose Siege Mode", gs);
        ChooseVultureMines cVMUrg = new ChooseVultureMines("Choose Urgent Vulture Mines", gs);
        ChooseCharonBoosters cCBUrg = new ChooseCharonBoosters("Choose Urgent Charon Boosters", gs);
        ChooseMarineRange cMRUrg = new ChooseMarineRange("Choose Urgent Marine Range", gs);
        ResearchUpgrade rUUrg = new ResearchUpgrade("Research Urgent Upgrade", gs);
        BrainSelector chooseUrgentUp = new BrainSelector("Choose Urgent Upgrade");
        chooseUrgentUp.addSubNode(new BrainSequence("Check SU", new BrainCondition("Want SU", () -> gs.getStrat().techToResearch.contains(TechType.Stim_Packs)), cSU, cRUUrg));
        chooseUrgentUp.addSubNode(new BrainSequence("Check SM", new BrainCondition("Want SM", () -> gs.macro.wantsSiegeMode(gs)), cSM, cRUUrg));
        chooseUrgentUp.addSubNode(new BrainSequence("Check VM Urgent",
                new BrainCondition("Want VM Urgent", () -> ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(gs)),
                cVMUrg, cRUUrg));
        chooseUrgentUp.addSubNode(new BrainSequence("Check CB Urgent",
                new BrainCondition("Want CB Urgent", () -> ChooseCharonBoosters.shouldUrgentCharonBoosters(
                        gs.getStrat().upgradesToResearch.contains(UpgradeType.Charon_Boosters),
                        Util.countUnitTypeSelf(UnitType.Terran_Goliath),
                        ChooseCharonBoosters.hasConfirmedAirThreat())),
                cCBUrg, cRUUrg));
        chooseUrgentUp.addSubNode(new BrainSequence("Check MR Urgent",
                new BrainCondition("Want MR Urgent", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.U_238_Shells)
                        && Util.countUnitTypeSelf(UnitType.Terran_Marine) >= 6),
                cMRUrg, cRUUrg));
        BrainSequence urgentUpgrader = new BrainSequence("Urgent Upgrader", chooseUrgentUp, rUUrg);
        urgentUpgradeTree = new BrainTree("Urgent Technology");
        urgentUpgradeTree.addSubNode(urgentUpgrader);

        // Tier 5: Secondary upgrades (runs AFTER trainTree & macroBuildTree)
        CheckResourcesUpgrade cRU = new CheckResourcesUpgrade("Check Resources Upgrade", gs);
        ChooseVultureMines cVM = new ChooseVultureMines("Choose Vulture Mines", gs);
        ChooseWraithCloak cWC = new ChooseWraithCloak("Choose Wraith Cloak", gs);
        ChooseIrradiate cI = new ChooseIrradiate("Choose Irradiate", gs);
        ChooseEMP cEMP = new ChooseEMP("Choose EMP", gs);
        ChooseArmorMechUp cAMU = new ChooseArmorMechUp("Choose Armor mech upgrade", gs);
        ChooseWeaponMechUp cWMU = new ChooseWeaponMechUp("Choose weapon mech upgrade", gs);
        ChooseArmorInfUp cAIU = new ChooseArmorInfUp("Choose Armor inf upgrade", gs);
        ChooseWeaponInfUp cWIU = new ChooseWeaponInfUp("Choose Weapon inf upgrade", gs);
        ChooseMarineRange cMR = new ChooseMarineRange("Choose Marine Range upgrade", gs);
        ChooseCharonBoosters cCB = new ChooseCharonBoosters("Choose Charon Boosters", gs);
        ChooseVultureSpeed cVS = new ChooseVultureSpeed("Choose Vulture Speed", gs);
        ResearchUpgrade rU = new ResearchUpgrade("Research Upgrade", gs);
        BrainCondition allowSecondaryTech = new BrainCondition("Allow Secondary Upgrades", 
                () -> !gs.macro.waitsForSiegeMode(gs) && !gs.macro.shouldDelayNonEssentialTech(gs.macro.buildContext(gs)));
        BrainSelector ChooseUP = new BrainSelector("Choose Upgrade");
        ChooseUP.addSubNode(new BrainSequence("Try Irr", cI, cRU));
        ChooseUP.addSubNode(new BrainSequence("Try EMP", cEMP, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check MR", new BrainCondition("Want MR", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.U_238_Shells)), cMR, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check WIU", new BrainCondition("Want WIU", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.Terran_Infantry_Weapons)), cWIU, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check AIU", new BrainCondition("Want AIU", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.Terran_Infantry_Armor)), cAIU, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check VM", new BrainCondition("Want VM", () -> gs.getStrat().techToResearch.contains(TechType.Spider_Mines)), cVM, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check CB", new BrainCondition("Want CB", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.Charon_Boosters)), cCB, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check WC", new BrainCondition("Want WC", () -> gs.getStrat().techToResearch.contains(TechType.Cloaking_Field)), cWC, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check VS", new BrainCondition("Want VS", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.Ion_Thrusters)), cVS, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check WMU", new BrainCondition("Want WMU", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.Terran_Vehicle_Weapons)), cWMU, cRU));
        ChooseUP.addSubNode(new BrainSequence("Check AMU", new BrainCondition("Want AMU", () -> gs.getStrat().upgradesToResearch.contains(UpgradeType.Terran_Vehicle_Plating)), cAMU, cRU));
        BrainSequence Upgrader = new BrainSequence("Upgrader", allowSecondaryTech, ChooseUP, rU);
        upgradeTree = new BrainTree("Technology");
        upgradeTree.addSubNode(Upgrader);
    }

    private static void initAddonBuildTree() {
        // Tier 1.75: First critical addons (1st Machine Shop, 1st Comsat, 1st Control Tower) before trainTree
        BuildAddon bAUrg = new BuildAddon("Build Urgent Addon", gs);
        CheckResourcesAddon cRAUrg = new CheckResourcesAddon("Check Resources Urgent Addon", gs);
        ChooseComsatStation cCSUrg = new ChooseComsatStation("Choose Urgent Comsat Station", gs, true);
        ChooseMachineShop cMSUrg = new ChooseMachineShop("Choose Urgent Machine Shop", gs, true);
        ChooseTower cTUrg = new ChooseTower("Choose Urgent Control Tower", gs, true);
        BrainSelector chooseUrgentAddon = new BrainSelector("Choose Urgent Addon");
        if (gs.getStrat().buildAddons.contains(UnitType.Terran_Machine_Shop))
            chooseUrgentAddon.addSubNode(new BrainSequence("Try Urg MS", cMSUrg, cRAUrg));
        if (gs.getStrat().buildAddons.contains(UnitType.Terran_Comsat_Station))
            chooseUrgentAddon.addSubNode(new BrainSequence("Try Urg CS", cCSUrg, cRAUrg));
        if (gs.getStrat().buildAddons.contains(UnitType.Terran_Control_Tower))
            chooseUrgentAddon.addSubNode(new BrainSequence("Try Urg CT", cTUrg, cRAUrg));
        BrainSequence urgentAddon = new BrainSequence("Urgent Addon", chooseUrgentAddon, bAUrg);
        urgentAddonTree = new BrainTree("Urgent Addon Build Tree");
        urgentAddonTree.addSubNode(urgentAddon);

        // Tier 4: Additional addons (after trainTree & macroBuildTree)
        BuildAddon bA = new BuildAddon("Build Addon", gs);
        CheckResourcesAddon cRA = new CheckResourcesAddon("Check Resources Addon", gs);
        ChooseComsatStation cCS = new ChooseComsatStation("Choose Comsat Station", gs, false);
        ChooseMachineShop cMS = new ChooseMachineShop("Choose Machine Shop", gs, false);
        ChooseTower cT = new ChooseTower("Choose Control Tower", gs, false);
        BrainSelector ChooseAddon = new BrainSelector("Choose Addon");
        if (gs.getStrat().buildAddons.contains(UnitType.Terran_Machine_Shop))
            ChooseAddon.addSubNode(new BrainSequence("Try MS", cMS, cRA));
        if (gs.getStrat().buildAddons.contains(UnitType.Terran_Comsat_Station))
            ChooseAddon.addSubNode(new BrainSequence("Try CS", cCS, cRA));
        if (gs.getStrat().buildAddons.contains(UnitType.Terran_Control_Tower))
            ChooseAddon.addSubNode(new BrainSequence("Try CT", cT, cRA));
        BrainSequence Addon = new BrainSequence("Addon", ChooseAddon, bA);
        addonBuildTree = new BrainTree("Addon Build Tree");
        addonBuildTree.addSubNode(Addon);
    }

    private static void initIslandTree() {
        CheckIslands chI = new CheckIslands("Check islands", gs);
        CheckExpandingIsland cEI = new CheckExpandingIsland("Check Expanding To Island", gs);
        CheckDropped chD = new CheckDropped("Check Dropped", gs);
        CheckBlockingMinerals cBM = new CheckBlockingMinerals("Check Blocking minerals", gs);
        CheckResourcesIsland cRI = new CheckResourcesIsland("Check resources Island", gs);
        MoveIsland mI = new MoveIsland("Move Island", gs);
        ChooseDropShip cD = new ChooseDropShip("Choose DropShip", gs);
        ChooseIsland cI = new ChooseIsland("Choose Island", gs);
        ChooseWorkerDrop cWD = new ChooseWorkerDrop("Choose Worker Drop", gs);
        SendToDrop sD = new SendToDrop("Send To Drop", gs);
        BrainSequence chooseThings = new BrainSequence("Choose things", cD, cI, cWD, sD);
        BrainSequence expand = new BrainSequence("Island expand", cEI, chD, cBM, cRI, mI);
        BrainSelector expanding = new BrainSelector("Check if already expanding", expand, cEI, chooseThings);
        BrainSequence islandExpansion = new BrainSequence("island expansion", chI, expanding);
        islandTree = new BrainTree("islandTree");
        islandTree.addSubNode(islandExpansion);
    }

    private void run() {
        client = new BWClient(this);
        // On Linux the client would wait forever for the next game once StarCraft closes
        boolean playManyGames = System.getProperty("os.name").startsWith("Windows");
        client.startGame(new BWClientConfiguration.Builder().withAutoContinue(playManyGames).build());
    }

    private static void initScoutingTree() {
        CheckScout cSc = new CheckScout("Check Scout", gs);
        ChooseScout chSc = new ChooseScout("Choose Scouter", gs);
        SendScout sSc = new SendScout("Send Scout", gs);
        CheckMineralWalk cMW = new CheckMineralWalk("Check Mineral Walk", gs);
        CheckVisibleBase cVB = new CheckVisibleBase("Check visible Base", gs);
        CheckEnemyBaseVisible cEBV = new CheckEnemyBaseVisible("Check Enemy Base Visible", gs);
        scoutingTree = buildScoutingTree(cSc, chSc, sSc, cMW, cVB, cEBV);
    }

    public static BrainTree buildScoutingTree(
            BrainNode cSc,
            BrainNode chSc,
            BrainNode sSc,
            BrainNode cMW,
            BrainNode cVB,
            BrainNode cEBV) {
        BrainSequence scoutFalse = new BrainSequence("Scout ", cSc, chSc, sSc);
        BrainSelector enemyFound = new BrainSelector("Enemy found in base location", cEBV, sSc);
        BrainSequence scoutTrue = new BrainSequence("Scout True", cMW, new BrainSucceeder("Check visible Base", cVB), enemyFound);
        BrainSelector scouting = new BrainSelector("Select Scouting Plan", scoutFalse, scoutTrue);
        BrainTree tree = new BrainTree("Movement Tree");
        tree.addSubNode(scouting);
        return tree;
    }

    private static void initDefenseTree() {
        CheckPerimeter cP = new CheckPerimeter("Check Perimeter", gs);
        ChooseDefensePosition cDP = new ChooseDefensePosition("Choose Defence Position", gs);
        SendDefenders sD = new SendDefenders("Send Defenders", gs);
        BrainSequence defense = new BrainSequence("Defence", cP, cDP, sD);
        defenseTree = new BrainTree("Defence Tree");
        defenseTree.addSubNode(defense);
    }

    private static void initRepairTree() {
        CheckBuildingFlames cBF = new CheckBuildingFlames("Check building in flames", gs);
        ChooseRepairer cR = new ChooseRepairer("Choose Repairer", gs);
        Repair R = new Repair("Repair Building", gs);
        BrainSequence Repair = new BrainSequence("Repair", cBF, cR, R);
        repairTree = new BrainTree("RepairTree");
        repairTree.addSubNode(Repair);
    }

    private static void initBuildingLotTree() {
        CheckBuildingsLot chBL = new CheckBuildingsLot("Check Buildings Lot", gs);
        ChooseBlotWorker cBW = new ChooseBlotWorker("Choose Building Lot worker", gs);
        ChooseBuildingLot cBLot = new ChooseBuildingLot("Choose Building Lot building", gs);
        FinishBuilding fB = new FinishBuilding("Finish Building", gs);
        BrainSequence BLot = new BrainSequence("Building Lot", chBL, cBLot, cBW, fB);
        buildingLotTree = new BrainTree("Building Lot Tree");
        buildingLotTree.addSubNode(BLot);
    }

    private static void initScanTree() {
        CheckScan cScan = new CheckScan("Check scan", gs);
        Scan s = new Scan("Scan", gs);
        BrainSequence Scanning = new BrainSequence("Scanning", cScan, s);
        scannerTree = new BrainTree("Scanner Tree");
        scannerTree.addSubNode(Scanning);
    }

    private static void initHarassTree() {
        CheckHarasser cH = new CheckHarasser("Check Harasser", gs);
        CheckExplorer cE = new CheckExplorer("Check Explorer", gs);
        ChooseWorkerToHarass cWTH = new ChooseWorkerToHarass("Check Worker to Harass", gs);
        ChooseBuilderToHarass cWTB = new ChooseBuilderToHarass("Check Worker to Harass", gs);
        CheckHarasserAttacked cHA = new CheckHarasserAttacked("Check Harasser Attacked", gs);
        ChooseBuildingToHarass cBTH = new ChooseBuildingToHarass("Check Building to Harass", gs);
        Explore E = new Explore("Explore", gs);
        HarassWorker hW = new HarassWorker("Bother SCV", gs);
        BrainSelector bOw = new BrainSelector("Choose Builder or Worker or Building", cWTH, cWTB, cBTH);
        BrainSequence harassAttack = new BrainSequence("Harass", cHA, bOw, hW);
        BrainSequence explorer = new BrainSequence("Explorer", cE, E);
        BrainSelector eOh = new BrainSelector("Explorer or harasser", explorer, harassAttack);
        BrainSequence harass = new BrainSequence("Harass", cH, eOh);
        botherTree = new BrainTree("Harass Tree");
        botherTree.addSubNode(harass);
    }

    private static void initCollectTree() {
        CollectGas cg = new CollectGas("Collect Gas", gs);
        CollectMineral cm = new CollectMineral("Collect Mineral", gs);
        FreeWorker fw = new FreeWorker("No Union", gs);
        BrainSelector collectResources = new BrainSelector("Collect Melted Cash", cg, cm);
        BrainSequence collect = new BrainSequence("Collect", fw, collectResources);
        collectTree = new BrainTree("Recollection Tree");
        collectTree.addSubNode(collect);
    }

    // JBWAPI does not catch what the events throw, and a closed bot loses the game
    @Override
    public void onStart() {
        try {
            ConfigManager.readConfig();
            if (ConfigManager.getConfig().ecgConfig.humanMode) {
                ConfigManager.getConfig().ecgConfig.sounds = false;
                ConfigManager.getConfig().ecgConfig.debugConsole = false;
                ConfigManager.getConfig().ecgConfig.debugScreen = false;
                ConfigManager.getConfig().ecgConfig.debugText = false;
                ConfigManager.getConfig().ecgConfig.enableCherryVisDump = false;
                ConfigManager.getConfig().ecgConfig.enableLatCom = true;
                ConfigManager.getConfig().ecgConfig.forceStrat = "";
                ConfigManager.getConfig().ecgConfig.sscait = true;
            }
            if (!ConfigManager.getConfig().ecgConfig.debugConsole) {
                // Cross-platform null OutputStream (safe on Windows, Linux, and OpenBW)
                PrintStream nullOut = new PrintStream(new OutputStream() {
                    @Override
                    public void write(int b) {
                    }
                });
                System.setErr(nullOut);
                System.setOut(nullOut);
            }
            first = false;
            path = null;
            VultureAgent.resetStaticState();
            ecgberht.Agents.VultureTactics.resetStaticState();
            BuildingMap.resetStaticState();
            Squad.resetStaticState();
            ecgberht.Util.UtilMicro.resetStaticState();
            ecgberht.Util.TankMicro.resetStaticState();
            ecgberht.Util.FocusFire.resetStaticState();
            ecgberht.Util.ScanLogic.resetStaticState();
            bw = client.getGame();
            self = bw.self();
            skycladObserver = new CameraModule(self.getStartLocation(), bw);
            debugManager = new DebugManager(bw, skycladObserver);
            IntelligenceAgency.onStartIntelligenceAgency(bw.enemy());
            if (!ConfigManager.getConfig().ecgConfig.enableLatCom) bw.setLatCom(false);
            else bw.setLatCom(true);
            if (ConfigManager.getConfig().bwapiConfig.completeMapInformation) bw.enableFlag(Flag.CompleteMapInformation);
            if (ConfigManager.getConfig().bwapiConfig.frameSkip > 0)
                bw.setFrameSkip(ConfigManager.getConfig().bwapiConfig.frameSkip);
            if (ConfigManager.getConfig().bwapiConfig.localSpeed >= 0)
                bw.setLocalSpeed(ConfigManager.getConfig().bwapiConfig.localSpeed);
            if (ConfigManager.getConfig().bwapiConfig.userInput) bw.enableFlag(Flag.UserInput);
            bwem = new BWEM(bw);
            try {
                bwem.initialize();
                bwem.getMap().enableAutomaticPathAnalysis();
                if (!bw.mapHash().equals("e6d0144e14315118d916905ff5e7045f68db541e")) // Aztec KSL crash fix
                    bwem.getMap().assignStartingLocationsToSuitableBases();
            } catch (Exception bwemEx) {
                System.err.println("BWEM initialize fallback for custom map: " + bwemEx.getMessage());
            }
            gs = new GameState(bw, bwem);
            if (bw.mapHash().equals("69a3b6a5a3d4120e47408defd3ca44c954997948")) { // Hitchhiker
                Util.sendText("Hitchhiker :(");
            }
            gs.baseManager = new BaseManager(bwem);
            gs.initEnemyRace();
            String enemyName = bw.enemy() != null ? bw.enemy().getName() : "Sandbox";
            Race enemyRaceInit = bw.enemy() != null ? bw.enemy().getRace() : Race.Unknown;
            gs.learningManager.onStart(enemyName, Util.raceToString(enemyRaceInit));
            gs.alwaysPools();
            if (gs.enemyRace == Race.Zerg && gs.learningManager.isNaughty()) gs.playSound("rushed.mp3");
            gs.scipio = new StrategyManager();
            //gs.scipio.updateStrat();
            IntelligenceAgency.setStartStrat(gs.getStrat().name);
            gs.initStartLocations();
            boolean fortress = bw.mapHash().equals("83320e505f35c65324e93510ce2eafbaa71c9aa1"); // Fortress
            int totalAreas = (bwem != null && bwem.getMap() != null) ? bwem.getMap().getAreas().size() : 0;
            bwem.Area startArea = (bwem != null && bwem.getMap() != null && self.getStartLocation().isValid(bw))
                    ? bwem.getMap().getArea(self.getStartLocation()) : null;
            if (bwem != null && bwem.getMap() != null) {
                for (Base b : bwem.getMap().getBases()) {
                    if (fortress) {
                        if (b.getMinerals().size() < 3) continue;
                        if (gs.fortressSpecialBLsTiles.contains(b.getLocation()))
                            gs.fortressSpecialBLs.put(b, gs.getMineralWalkPatchesFortress(b));
                        gs.BLs.add(b);

                    } else {
                        boolean sameAsStart = b.getArea() != null && b.getArea().equals(startArea);
                        int neighbors = b.getArea() != null ? b.getArea().getAccessibleNeighbors().size() : 0;
                        if (ecgberht.Util.ScenarioDetector.isIslandArea(totalAreas, neighbors, sameAsStart))
                            gs.islandBases.add(b); // Island expansions re-enabled
                        else gs.BLs.add(b);
                    }
                }
            }
            if (bw.mapHash().equals("666dd28cd3c85223ebc749a481fc281e58221e4a")) { // GoldRush
                gs.initMineralWalkPatches();
            }
            gs.initBlockingMinerals();
            gs.initBaseLocations();
            gs.checkBasesWithBLockingMinerals();
            gs.initChokes();
            // Detect small custom test scenarios (Chaoslauncher micro/macro maps)
            boolean hasInitialCC = false;
            boolean hasInitialWorker = false;
            boolean hasInitialCombat = false;
            for (Unit u : self.getUnits()) {
                if (u == null || !u.exists()) continue;
                UnitType ut = u.getType();
                if (ut == UnitType.Terran_Command_Center) hasInitialCC = true;
                else if (ut.isWorker()) hasInitialWorker = true;
                else if (!ut.isBuilding() && (ut.canAttack() || ut.isSpellcaster() || ut == UnitType.Terran_Medic || ut == UnitType.Terran_Dropship))
                    hasInitialCombat = true;
            }
            gs.testScenarioMode = ecgberht.Util.ScenarioDetector.isCustomTestScenario(
                    ConfigManager.getConfig().ecgConfig.testScenarioMode,
                    gs.BLs.size(),
                    bw.mapWidth(),
                    bw.mapHeight(),
                    hasInitialCC,
                    hasInitialWorker,
                    hasInitialCombat);
            gs.supplyMan.syncFromPlayer(self);
            IntelligenceAgency.EnemyStrats ES = IntelligenceAgency.getEnemyStrat();
            if (gs.mainChoke != null && (ES == IntelligenceAgency.EnemyStrats.ZealotRush
                    || ES == IntelligenceAgency.EnemyStrats.EarlyPool)) {
                gs.mil.defendPosition = gs.mainChoke.getCenter().toPosition();
            }
            gs.map = new BuildingMap(bw, bw.self(), bwem);
            gs.map.initMap();
            gs.resetTestMap();            // Trees Initializations
            initCollectTree();
            initTrainTree();
            initBuildTree();
            initScoutingTree();
            initDefenseTree();
            initUpgradeTree();
            initAddonBuildTree();
            initIslandTree();
            initHarassTree();
            initScanTree();
            initRepairTree();
            initBuildingLotTree();
            initMainTree();
            gs.silentCartographer = new Cartographer(bw.mapWidth(), bw.mapHeight());
            gs.threatMap = new ecgberht.Util.ThreatMap(bw.mapWidth(), bw.mapHeight());
            gs.threatMap.initWalkability(bw);
            gs.threatMap.initNeutralBlockers(bwem, bw);
            ecgberht.bweb.BWEB.onStart(bwem);
            if (ConfigManager.getConfig().ecgConfig.enableSkyCladObserver) skycladObserver.toggle();
            cherryVisDumper = new CherryVisDumper(gs);
            cherryVisDumper.onStart();
            cherryVisDumper.logEvent(0, ecgberht.bweb.Wall.Walls.describe());
            maxFramesLimit = -1;
            String maxFramesEnv = System.getenv("ECGBERHT_MAX_FRAMES");
            if (maxFramesEnv != null && !maxFramesEnv.trim().isEmpty()) {
                try {
                    maxFramesLimit = Integer.parseInt(maxFramesEnv.trim());
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (Throwable e) {
            System.err.println("onStart Exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onFrame() {
        try {
            // Testing
            if (gs.enemyMainBase != null) {
                if (path == null) {
                    if (gs.naturalChoke != null) {
                        path = gs.silentCartographer.getWalkablePath(gs.naturalChoke.getCenter(), gs.enemyMainBase.getLocation().toWalkPosition());
                    } else {
                        path = gs.silentCartographer.getWalkablePath(self.getStartLocation().toWalkPosition(), gs.enemyMainBase.getLocation().toWalkPosition());
                    }
                } else if(ConfigManager.getConfig().ecgConfig.debugScreen) {
                    for (org.bk.ass.path.Position p : path.path) {
                        Position pos = new WalkPosition(p.x, p.y).toPosition();
                        bw.drawCircleMap(pos, 4, Color.Red, true);
                    }
                }
            }
            if (gs == null || mainTree == null) return;
            gs.frameCount = bw.getFrameCount();
            gs.readUnits();
            if (maxFramesLimit > 0 && gs.frameCount >= maxFramesLimit) {
                bw.leaveGame();
                return;
            }
            gs.baseManager.updateGarrisons();
            skycladObserver.onFrame();
            gs.fix();
            if (gs.frameCount % 12 == 0) {
                ecgberht.bweb.BWEB.onFrame();
            }
            if (gs.frameCount % 24 == 0) {
                gs.enemyChokes.clear();
                java.util.Set<bwem.ChokePoint> uniqueChokes = new java.util.LinkedHashSet<>();
                if (gs.enemyMainBase != null && gs.enemyMainBase.getArea() != null)
                    uniqueChokes.addAll(gs.enemyMainBase.getArea().getChokePoints());
                if (gs.enemyNaturalBase != null && gs.enemyNaturalBase.getArea() != null)
                    uniqueChokes.addAll(gs.enemyNaturalBase.getArea().getChokePoints());
                gs.enemyChokes.addAll(uniqueChokes);
            }
            gs.unitStorage.onFrame();
            mainTree.executeTree();
            debugManager.onFrame(gs);
            if (cherryVisDumper != null) cherryVisDumper.onFrame();
        } catch (Throwable e) {
            System.err.println("onFrame Exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onEnd(boolean arg0) {
        try {
            if (gs == null) return;
            String name = bw.enemy() != null ? bw.enemy().getName() : "Sandbox";
            if (arg0) Util.sendText("gg wp " + name);
            else Util.sendText("gg wp! " + name + ", next game I will not lose!");
            if (bw.mapHash().equals("6f5295624a7e3887470f3f2e14727b1411321a67"))
                gs.getStrat().name = "PlasmaWraithHell";
            String oldStrat = IntelligenceAgency.getStartStrat();
            if (cherryVisDumper != null) cherryVisDumper.onEnd(arg0, oldStrat);
            if (oldStrat != null && !oldStrat.equals(gs.getStrat().name)) gs.getStrat().name = oldStrat;
            if (!gs.testScenarioMode && bw.enemy() != null) {
                gs.learningManager.onEnd(gs.getStrat().name, gs.mapSize, arg0, name, gs.enemyRace,
                        bw.mapFileName().replace(".scx", "").replace(".scm", ""), gs.enemyIsRandom, IntelligenceAgency.getEnemyOpening());
            }
        } catch (Throwable e) {
            System.err.println("onEnd Exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onNukeDetect(Position arg0) {

    }

    @Override
    public void onPlayerLeft(Player arg0) {

    }

    @Override
    public void onReceiveText(Player arg0, String arg1) {

    }

    @Override
    public void onSaveGame(String arg0) {

    }

    @Override
    public void onSendText(String arg0) {
        try {
            debugManager.keyboardInteraction(arg0);
        } catch (Throwable e) {
            System.err.println("onSendText Exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onUnitCreate(Unit arg0) {
        try {
            if (arg0 == null) return;
            ecgberht.bweb.BWEB.onUnitDiscover(arg0);
            if (arg0.getType().isMineralField() || arg0.getType() == UnitType.Resource_Vespene_Geyser || arg0.getType().isSpecialBuilding()
                    || arg0.getType().isCritter() || arg0.getType() == UnitType.Spell_Scanner_Sweep) return;
            if (arg0.getType().isResourceDepot()) gs.baseManager.onCreate(arg0);
            UnitType type = arg0.getType();
            if (!type.isNeutral() && !type.isSpecialBuilding()) {
                if (arg0.getType().isBuilding()) {
                    if (arg0.getPlayer().getID() == self.getID()) {
                        gs.unitStorage.onUnitCreate(arg0);
                        if (arg0.getType() != UnitType.Terran_Command_Center || gs.isHomeCommandCenter(arg0)) {
                            gs.map.updateMap(arg0.getTilePosition(), type, false);
                            gs.resetTestMap();
                        } else if (getGs().iReallyWantToExpand) getGs().iReallyWantToExpand = false;
                        if (arg0.getType().isAddon()) return;
                        if (arg0.getType() == UnitType.Terran_Command_Center && bw.getFrameCount() == 0) return;
                        if (arg0.getType() == UnitType.Terran_Bunker && gs.learningManager.isNaughty() && gs.enemyRace == Race.Zerg
                                && !gs.holdsNaturalLine()) {
                            gs.mil.defendPosition = arg0.getPosition();
                        }
                        Unit worker = arg0.getBuildUnit();
                        if (worker != null) {
                            if (gs.eco.workerBuild.containsKey(worker) && type.equals(gs.eco.workerBuild.get(worker).first)) {
                                gs.eco.workerTask.put(worker, arg0);
                                gs.eco.deltaCash.first -= type.mineralPrice();
                                gs.eco.deltaCash.second -= type.gasPrice();
                                gs.eco.workerBuild.remove(worker);
                            }
                        }
                    }
                } else if (arg0.getPlayer().getID() == self.getID()) {
                    if (gs.bw.getFrameCount() > 0) gs.supplyMan.onCreate(arg0);
                    if (arg0.getType() == UnitType.Terran_Vulture) gs.mil.vulturesTrained++;
                    if (arg0.getType() == UnitType.Terran_Wraith) gs.mil.wraithsTrained++;
                    if (Util.isSiegeTank(arg0.getType())) {
                        gs.mil.tanksTrained++;
                        if (gs.mil.tanksTrained == 3 && gs.getStrat().name.equals("JoyORush")) {
                            gs.getStrat().trainUnits.add(UnitType.Terran_Vulture);
                            gs.getStrat().upgradesToResearch.add(UpgradeType.Ion_Thrusters);
                            gs.getStrat().techToResearch.add(TechType.Spider_Mines);
                            transition();
                        }
                    }
                }
            }
        } catch (Throwable e) {
            System.err.println("onUnitCreate exception");
            e.printStackTrace();
        }
    }

    /** Starts using a finished Command Center that stands on its base. */
    public static void registerCommandCenter(Unit commandCenter) {
        gs.baseManager.onCreate(commandCenter);
        Base ccBase = Util.getClosestBaseLocation(commandCenter.getPosition());
        if (ccBase != null) {
            if (!gs.islandBases.isEmpty() && gs.islandBases.contains(ccBase))
                gs.islandCCs.put(ccBase, commandCenter);
            else gs.CCs.put(ccBase, commandCenter);
            if (gs.getStrat().name.equals("BioMechGreedyFE") && Util.getNumberCCs() > 2)
                gs.getStrat().raxPerCC = 3;
            else if (gs.getStrat().name.equals("BioMechGreedyFE") && Util.getNumberCCs() < 3)
                gs.getStrat().raxPerCC = 2;
            gs.addNewResources(ccBase);
            if (gs.frameCount != 0 && gs.firstExpand && ccBase.getArea() != null && ccBase.getArea().equals(gs.naturalArea) && !ecgberht.Modules.MacroManager.isUnderRealBaseAttack(gs))
                gs.workerTransfer();
            if (gs.frameCount == 0 && gs.mainCC == null) gs.mainCC = new MutablePair<>(ccBase, commandCenter);
        }
        if (gs.frameCount != 0 && gs.firstExpand) {
            gs.firstExpand = false;
            if (gs.getStrat().name.equals("14CC")) {
                gs.scipio.choose14CCTransition();
                transition();
            }
            if (gs.naturalChoke != null)
                gs.mil.defendPosition = gs.naturalChoke.getCenter().toPosition();
        }
        if (commandCenter.getAddon() != null && !gs.tech.CSs.contains(commandCenter.getAddon())) {
            gs.tech.CSs.add(commandCenter.getAddon());
        }
    }

    @Override
    public void onUnitComplete(Unit arg0) {
        try {
            if (arg0.getType().isMineralField() || arg0.getType() == UnitType.Resource_Vespene_Geyser || arg0.getType().isSpecialBuilding()
                    || arg0.getType().isCritter() || arg0.getType() == UnitType.Spell_Scanner_Sweep) {
                return;
            }
            skycladObserver.moveCameraUnitCompleted(arg0);
            UnitType type = arg0.getType();
            if (!type.isNeutral() && arg0.getPlayer().getID() == self.getID()) {
                gs.unitStorage.onUnitComplete(arg0);
                if (gs.bw.getFrameCount() > 0) gs.supplyMan.onComplete(arg0);
                if (type.isBuilding()) {
                    gs.tech.builtBuildings++;
                    if (type.isRefinery()) {
                        for (Entry<Unit, Boolean> r : gs.vespeneGeysers.entrySet()) {
                            if (r.getKey().getInitialTilePosition().equals(arg0.getTilePosition())) {
                                gs.vespeneGeysers.put(r.getKey(), true);
                                break;
                            }
                        }
                        boolean assignedWorker = false;
                        for (Entry<Unit, Unit> u : gs.eco.workerTask.entrySet()) {
                            if (u.getValue().equals(arg0)) {
                                Unit refBuilder = u.getKey();
                                gs.eco.workerGas.put(refBuilder, arg0);
                                gs.eco.workerTask.remove(refBuilder);
                                refBuilder.gather(arg0, false);
                                assignedWorker = true;
                                break;
                            }
                        }
                        gs.eco.refineriesAssigned.put(arg0, assignedWorker ? 1 : 0);
                        gs.tech.builtRefinery++;
                    } else {
                        if (type == UnitType.Terran_Command_Center) {
                            if (gs.isHomeCommandCenter(arg0)) {
                                gs.mil.agents.put(arg0, new ecgberht.Agents.FloatingCommandCenterAgent(arg0));
                            } else {
                                registerCommandCenter(arg0);
                            }
                        }
                        if (type == UnitType.Terran_Comsat_Station) gs.tech.CSs.add(arg0);
                        if (type == UnitType.Terran_Bunker) gs.tech.DBs.put(arg0, new TreeSet<>());
                        if (type == UnitType.Terran_Engineering_Bay || type == UnitType.Terran_Academy) {
                            gs.tech.UBs.add(arg0);
                        }
                        if (type == UnitType.Terran_Barracks) gs.tech.MBs.add(arg0);
                        if (type == UnitType.Terran_Factory) gs.tech.Fs.add(arg0);
                        if (type == UnitType.Terran_Starport) gs.tech.Ps.add(arg0);
                        if (type == UnitType.Terran_Science_Facility) gs.tech.UBs.add(arg0);
                        if (type == UnitType.Terran_Control_Tower) gs.tech.UBs.add(arg0);
                        if (type == UnitType.Terran_Armory) gs.tech.UBs.add(arg0);
                        if (type == UnitType.Terran_Supply_Depot) gs.SBs.add(arg0);
                        if (type == UnitType.Terran_Machine_Shop) gs.tech.UBs.add(arg0);
                        if (type == UnitType.Terran_Missile_Turret) gs.tech.Ts.add(arg0);
                        for (Entry<Unit, Unit> u : gs.eco.workerTask.entrySet()) {
                            if (u.getValue().equals(arg0)) {
                                gs.workerIdle.add(u.getKey());
                                gs.eco.workerTask.remove(u.getKey());
                                break;
                            }
                        }
                    }
                } else if (type.isWorker()) gs.workerIdle.add(arg0);
                else if (type == UnitType.Terran_Vulture && !gs.getStrat().name.equals("TheNitekat") && !bw.mapHash().equals("666dd28cd3c85223ebc749a481fc281e58221e4a"))
                    gs.mil.agents.put(arg0, new VultureAgent(arg0));
                else if (type == UnitType.Terran_Dropship) {
                    DropShipAgent d = new DropShipAgent(arg0);
                    gs.mil.agents.put(arg0, d);
                } else if (type == UnitType.Terran_Science_Vessel) {
                    VesselAgent v = new VesselAgent(arg0);
                    gs.mil.agents.put(arg0, v);
                } else if (type == UnitType.Terran_Wraith) {
                    if (!gs.getStrat().name.equals("PlasmaWraithHell")) {
                        String name = gs.pickShipName();
                        gs.mil.agents.put(arg0, new WraithAgent(arg0, name));
                    } else {
                        UnitInfo wraithInfo = gs.unitStorage.getAllyUnits().get(arg0);
                        if (wraithInfo != null) gs.mil.myArmy.add(wraithInfo);
                    }
                } else if (type != UnitType.Terran_Vulture_Spider_Mine) {
                    gs.mil.myArmy.add(gs.unitStorage.getAllyUnits().get(arg0));
                    if (type.canMove()) {
                        if (gs.enemyMainBase != null && gs.silentCartographer.mapCenter.getDistance(gs.enemyMainBase.getLocation()) < arg0.getTilePosition().getDistance(gs.enemyMainBase.getLocation())) {
                            Position targetPos = gs.silentCartographer.mapCenter.toPosition();
                            if (!type.isFlyer()) {
                                Position wp = ecgberht.Util.UtilMicro.resolveGroundWaypoint(arg0.getPosition(), targetPos);
                                if (wp != null) targetPos = wp;
                            }
                            arg0.move(targetPos);
                        }
                    }
                }
            }
        } catch (Throwable e) {
            System.err.println("onUnitComplete exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onUnitDestroy(Unit arg0) {
        try {
            if (arg0 == null) return;
            if (cherryVisDumper != null) cherryVisDumper.onUnitDestroy(arg0);
            ecgberht.bweb.BWEB.onUnitDestroy(arg0);
            UnitType type = arg0.getType();
            if (gs.threatMap != null) {
                gs.threatMap.onNeutralUnitDestroyed(arg0);
            }
            if (bwem != null && bwem.getMap() != null
                    && (type.isMineralField() || type.isNeutral() || type.isSpecialBuilding()
                    || type == UnitType.Zerg_Egg)) {
                try {
                    bwem.getMap().onUnitDestroyed(arg0);
                } catch (Exception ignored) {
                    // BWEM throws if the mineral/static building was not registered at map start
                }
                ecgberht.Util.GroundPath.reset();
            }
            if (type.isMineralField()) {
                if (gs.eco.mineralsAssigned.containsKey(arg0)) {
                    gs.map.updateMap(arg0.getTilePosition(), type, true);
                    gs.resetTestMap();
                    List<Unit> aux = new ArrayList<>();
                    for (Entry<Unit, Unit> w : gs.eco.workerMining.entrySet()) {
                        if (arg0.equals(w.getValue())) {
                            w.getKey().stop(false);
                            gs.workerIdle.add(w.getKey());
                            aux.add(w.getKey());
                        }
                    }
                    for (Unit u : aux) gs.eco.workerMining.remove(u);
                    gs.eco.mineralsAssigned.remove(arg0);
                    gs.eco.mining = gs.eco.workerMining.size();
                }
            }
            if (!type.isBuilding() && !type.isRefinery() && type != UnitType.Resource_Vespene_Geyser
                    && type != UnitType.Spell_Scanner_Sweep && !first) {
                gs.playSound("first.mp3");
                first = true;
            }
            if (!type.isNeutral() && (!type.isSpecialBuilding() || type.isRefinery())) {
                if (arg0.getType().isResourceDepot()) gs.baseManager.onDestroy(arg0);
                if (self.isEnemy(arg0.getPlayer())) {
                    IntelligenceAgency.onDestroy(arg0, type);
                    if (arg0.equals(gs.chosenUnitToHarass)) gs.chosenUnitToHarass = null;
                    if (type.isBuilding()) {
                        if (!type.isResourceDepot()) gs.map.updateMap(arg0.getTilePosition(), type, true);
                    } else gs.initDefensePosition = arg0.getTilePosition();
                } else if (arg0.getPlayer().getID() == self.getID()) {
                    if (gs.bw.getFrameCount() > 0) gs.supplyMan.onDestroy(arg0);
                    if (arg0.getType().isWorker()) {
                        if (gs.getStrat().name.equals("ProxyBBS") || gs.getStrat().name.equals("ProxyEightRax")) {
                            UnitInfo ally = gs.unitStorage.getAllyUnits().get(arg0);
                            if (ally != null) gs.mil.myArmy.remove(ally);
                        }
                        for (Unit r : gs.eco.repairerTask.keySet()) {
                            if (r.equals(arg0)) {
                                gs.workerIdle.add(arg0);
                                gs.eco.repairerTask.remove(r);
                                break;
                            }
                        }
                        gs.workerIdle.remove(arg0);
                        if (arg0.equals(gs.naughtySCV)) gs.naughtySCV = null;
                        if (arg0.equals(gs.chosenScout)) gs.chosenScout = null;
                        if (arg0.equals(gs.chosenHarasser)) {
                            gs.chosenHarasser = null;
                            gs.chosenUnitToHarass = null;
                            getGs().firstScout = false;
                        }
                        if (arg0.equals(gs.chosenWorker)) gs.chosenWorker = null;
                        if (arg0.equals(gs.chosenRepairer)) gs.chosenRepairer = null;
                        for (Unit u : gs.eco.workerDefenders.keySet()) {
                            if (arg0.equals(u)) {
                                gs.eco.workerDefenders.remove(u);
                                break;
                            }
                        }
                        if (gs.eco.workerMining.containsKey(arg0)) {
                            Unit mineral = gs.eco.workerMining.get(arg0);
                            gs.eco.workerMining.remove(arg0);
                            if (gs.eco.mineralsAssigned.containsKey(mineral)) {
                                gs.eco.mining--;
                                gs.eco.mineralsAssigned.put(mineral, gs.eco.mineralsAssigned.get(mineral) - 1);
                            }
                        }
                        if (gs.eco.workerGas.containsKey(arg0)) {
                            Unit aux = gs.eco.workerGas.get(arg0);
                            Integer auxInt = gs.eco.refineriesAssigned.get(aux);
                            gs.eco.refineriesAssigned.put(aux, auxInt - 1);
                            gs.eco.workerGas.remove(arg0);
                        }
                        if (gs.eco.workerTask.containsKey(arg0)) {
                            if (!gs.islandBases.isEmpty() && gs.eco.workerTask.get(arg0).getType() == UnitType.Terran_Command_Center) {
                                Base ccBase = Util.getClosestBaseLocation(gs.eco.workerTask.get(arg0).getPosition());
                                if (gs.islandBases.contains(ccBase)) gs.islandExpand = false;
                            }
                            gs.tech.buildingLot.add(gs.eco.workerTask.get(arg0));
                            gs.tech.buildersLost.merge(gs.eco.workerTask.get(arg0), 1, Integer::sum);
                            gs.eco.workerTask.remove(arg0);
                        }
                        if (gs.eco.workerBuild.containsKey(arg0)) {
                            if (gs.eco.workerBuild.get(arg0).first == UnitType.Terran_Command_Center) {
                                bwem.Area buildArea = bwem != null && bwem.getMap() != null ? bwem.getMap().getArea(gs.eco.workerBuild.get(arg0).second) : null;
                                if (buildArea != null && buildArea.equals(gs.naturalArea)) {
                                    Unit b = !gs.tech.DBs.isEmpty() ? gs.tech.DBs.keySet().iterator().next() : null;
                                    if (b != null) gs.mil.defendPosition = b.getPosition();
                                    else if (gs.mainChoke != null) gs.mil.defendPosition = gs.mainChoke.getCenter().toPosition();
                                }
                                if (!gs.islandBases.isEmpty()) {
                                    Base ccBase = Util.getClosestBaseLocation(gs.eco.workerBuild.get(arg0).second.toPosition());
                                    if (ccBase != null && gs.islandBases.contains(ccBase)) gs.islandExpand = false;
                                }
                            }
                            gs.eco.deltaCash.first -= gs.eco.workerBuild.get(arg0).first.mineralPrice();
                            gs.eco.deltaCash.second -= gs.eco.workerBuild.get(arg0).first.gasPrice();
                            gs.eco.workerBuild.remove(arg0);
                        }
                    } else if (type.isBuilding()) {
                        boolean wasFlyingBuilding = arg0.isFlying()
                                || gs.mil.agents.get(arg0) instanceof ecgberht.Agents.FloatingBarracksAgent;
                        if ((type != UnitType.Terran_Command_Center || gs.isHomeCommandCenter(arg0)) && !wasFlyingBuilding) {
                            gs.map.updateMap(arg0.getTilePosition(), type, true);
                            BuildingMap.markKilledBuildingZone(arg0.getTilePosition(), type, gs.frameCount, 24 * 25);
                        }
                        java.util.Iterator<Entry<Unit, Unit>> repIt = gs.eco.repairerTask.entrySet().iterator();
                        while (repIt.hasNext()) {
                            Entry<Unit, Unit> r = repIt.next();
                            if (r.getValue().equals(arg0)) {
                                gs.workerIdle.add(r.getKey());
                                repIt.remove();
                            }
                        }
                        if (arg0.equals(gs.proxyBuilding)) gs.proxyBuilding = null;
                        for (Entry<Unit, Unit> w : gs.eco.workerTask.entrySet()) {
                            if (w.getValue().equals(arg0)) {
                                if (w.getValue().getType() == UnitType.Terran_Command_Center) {
                                    bwem.Area taskArea = bwem != null && bwem.getMap() != null ? bwem.getMap().getArea(w.getValue().getTilePosition()) : null;
                                    boolean isNat = (taskArea != null && taskArea.equals(gs.naturalArea))
                                            || (gs.BLs.size() > 1 && gs.BLs.get(1) != null && w.getValue().getTilePosition().equals(gs.BLs.get(1).getLocation()));
                                    if (isNat) {
                                        if (gs.CCs.size() < 2) gs.lastCancelledCCFrame = gs.frameCount;
                                        Unit b = !gs.tech.DBs.isEmpty() ? gs.tech.DBs.keySet().iterator().next() : null;
                                        if (b != null) gs.mil.defendPosition = b.getPosition();
                                        else if (gs.mainChoke != null) gs.mil.defendPosition = gs.mainChoke.getCenter().toPosition();
                                    }
                                    if (!gs.islandBases.isEmpty()) {
                                        Base ccBase = Util.getClosestBaseLocation(arg0.getPosition());
                                        if (ccBase != null && gs.islandBases.contains(ccBase)) gs.islandExpand = false;
                                    }
                                }
                                gs.eco.workerTask.remove(w.getKey());
                                gs.workerIdle.add(w.getKey());
                                break;
                            }
                        }
                        for (Unit w : gs.tech.buildingLot) {
                            if (w.equals(arg0)) {
                                bwem.Area lotArea = bwem != null && bwem.getMap() != null ? bwem.getMap().getArea(w.getTilePosition()) : null;
                                boolean isNat = w.getType() == UnitType.Terran_Command_Center && ((lotArea != null && lotArea.equals(gs.naturalArea))
                                        || (gs.BLs.size() > 1 && gs.BLs.get(1) != null && w.getTilePosition().equals(gs.BLs.get(1).getLocation())));
                                if (isNat) {
                                    if (gs.CCs.size() < 2) gs.lastCancelledCCFrame = gs.frameCount;
                                    Unit b = !gs.tech.DBs.isEmpty() ? gs.tech.DBs.keySet().iterator().next() : null;
                                    if (b != null) gs.mil.defendPosition = b.getPosition();
                                    else if (gs.mainChoke != null) gs.mil.defendPosition = gs.mainChoke.getCenter().toPosition();
                                }
                                gs.tech.buildingLot.remove(w);
                                break;
                            }
                        }
                        for (Unit u : gs.CCs.values()) {
                            if (u.equals(arg0)) {
                                gs.removeResources(arg0);
                                if (u.getAddon() != null) gs.tech.CSs.remove(u.getAddon());
                                Base destroyedBase = Util.getClosestBaseLocation(arg0.getPosition());
                                if (destroyedBase != null && (gs.naturalArea == null || !gs.naturalArea.equals(destroyedBase.getArea()))) {
                                    BuildingMap.markDestroyedCCBase(destroyedBase.getLocation(), gs.frameCount, 24 * 60 * 3);
                                }
                                bwem.Area ccArea = bwem != null && bwem.getMap() != null ? bwem.getMap().getArea(arg0.getTilePosition()) : null;
                                boolean isNat = (ccArea != null && ccArea.equals(gs.naturalArea))
                                        || (gs.BLs.size() > 1 && gs.BLs.get(1) != null && arg0.getTilePosition().equals(gs.BLs.get(1).getLocation()));
                                if (isNat && gs.mainChoke != null) {
                                    gs.mil.defendPosition = gs.mainChoke.getCenter().toPosition();
                                }
                                gs.CCs.values().removeIf(c -> c.equals(arg0));
                                if (isNat && gs.CCs.size() <= 1) {
                                    gs.lastCancelledCCFrame = gs.frameCount;
                                }
                                if (gs.mainCC != null && arg0.equals(gs.mainCC.second)) {
                                    if (!gs.CCs.isEmpty()) {
                                        for (Entry<Base, Unit> c : gs.CCs.entrySet()) {
                                            if (!c.getValue().equals(arg0)) {
                                                gs.mainCC = new MutablePair<>(c.getKey(), c.getValue());
                                                break;
                                            }
                                        }
                                    } else {
                                        gs.mainCC = null;
                                        break;
                                    }
                                }
                                break;
                            }
                        }
                        for (Unit u : gs.islandCCs.values()) {
                            if (u.equals(arg0)) {
                                gs.removeResources(arg0);
                                if (u.getAddon() != null) gs.tech.CSs.remove(u.getAddon());
                                Base destroyedIsland = Util.getClosestBaseLocation(arg0.getPosition());
                                if (destroyedIsland != null) {
                                    BuildingMap.markDestroyedCCBase(destroyedIsland.getLocation(), gs.frameCount, 24 * 60 * 3);
                                    gs.islandCCs.remove(destroyedIsland);
                                }
                                break;
                            }
                        }
                        gs.tech.CSs.remove(arg0);
                        gs.tech.Fs.remove(arg0);
                        gs.tech.MBs.remove(arg0);
                        if (arg0.equals(gs.proxyBuilding)) {
                            gs.proxyBuilding = null;
                            gs.getStrat().trainUnits.remove(UnitType.Terran_Vulture);
                        }
                        gs.tech.UBs.remove(arg0);
                        gs.SBs.remove(arg0);
                        gs.tech.Ts.remove(arg0);
                        gs.tech.Ps.remove(arg0);
                        if (type == UnitType.Terran_Bunker && gs.tech.DBs.containsKey(arg0)) {
                            gs.mil.myArmy.addAll(gs.tech.DBs.get(arg0));
                            gs.tech.DBs.remove(arg0);
                        }
                        if (type.isRefinery()) forgetRefinery(arg0);
                        gs.resetTestMap();
                    }
                    java.util.Iterator<Entry<Unit, Unit>> anyRepIt = gs.eco.repairerTask.entrySet().iterator();
                    while (anyRepIt.hasNext()) {
                        Entry<Unit, Unit> r = anyRepIt.next();
                        if (r.getValue() != null && r.getValue().equals(arg0)) {
                            gs.workerIdle.add(r.getKey());
                            anyRepIt.remove();
                        }
                    }
                    VultureAgent.clearDestroyedUnit(arg0);
                    ecgberht.Agents.Agent removedAgent = gs.mil.agents.remove(arg0);
                    if (removedAgent instanceof WraithAgent) {
                        gs.shipNames.add(((WraithAgent) removedAgent).name);
                    }
                    if (gs.designatedBaseScout != null && arg0.equals(gs.designatedBaseScout.myUnit)) {
                        gs.designatedBaseScout = null;
                    }
                    if (gs.mil.chosenDropShip != null && arg0.equals(gs.mil.chosenDropShip.myUnit)) {
                        gs.mil.chosenDropShip = null;
                        if (gs.chosenWorkerDrop != null) {
                            boolean onIsland = gs.chosenIsland != null && bwem != null && bwem.getMap() != null
                                    && gs.chosenIsland.getArea() != null
                                    && gs.chosenWorkerDrop.exists()
                                    && gs.chosenIsland.getArea().equals(bwem.getMap().getArea(gs.chosenWorkerDrop.getTilePosition()));
                            if (!onIsland) {
                                if (gs.chosenWorkerDrop.exists()) gs.workerIdle.add(gs.chosenWorkerDrop);
                                gs.chosenWorkerDrop = null;
                                gs.chosenIsland = null;
                                gs.islandExpand = false;
                            }
                        } else {
                            gs.chosenIsland = null;
                            gs.islandExpand = false;
                        }
                    }
                    UnitInfo ally = gs.unitStorage.getAllyUnits().get(arg0);
                    if (ally != null) gs.mil.myArmy.remove(ally);
                }
                gs.unitStorage.onUnitDestroy(arg0);
            }
        } catch (Throwable e) {
            System.err.println("OnUnitDestroy Exception");
            e.printStackTrace();
        }
    }

    private void forgetRefinery(Unit refinery) {
        if (gs.eco.refineriesAssigned.remove(refinery) == null) return;
        List<Unit> workers = new ArrayList<>();
        for (Entry<Unit, Unit> w : gs.eco.workerGas.entrySet()) {
            if (refinery.equals(w.getValue())) workers.add(w.getKey());
        }
        for (Unit u : workers) {
            gs.workerIdle.add(u);
            gs.eco.workerGas.remove(u);
        }
        for (Unit g : gs.vespeneGeysers.keySet()) {
            if (g.getInitialTilePosition().equals(refinery.getTilePosition())) gs.vespeneGeysers.put(g, false);
        }
    }

    @Override
    public void onUnitMorph(Unit arg0) {
        try {
            if (arg0 == null) return;
            if (cherryVisDumper != null) cherryVisDumper.onUnitMorph(arg0);
            ecgberht.bweb.BWEB.onUnitDiscover(arg0);
            UnitType type = arg0.getType();
            if (self.isEnemy(arg0.getPlayer())) {
                gs.unitStorage.onUnitMorph(arg0);
                IntelligenceAgency.onMorph(arg0, type);
                if (arg0.getType().isResourceDepot()) gs.baseManager.onCreate(arg0);
            }
            // A destroyed Refinery turns into a geyser
            if (type == UnitType.Resource_Vespene_Geyser) forgetRefinery(arg0);
            if (arg0.getType() == UnitType.Terran_Refinery && arg0.getPlayer().equals(self)) {
                for (Entry<Unit, Integer> r : gs.eco.refineriesAssigned.entrySet()) {
                    if (r.getKey().getTilePosition().equals(arg0.getTilePosition())) {
                        gs.map.updateMap(arg0.getTilePosition(), type, false);
                        gs.resetTestMap();
                        break;
                    }
                }
                for (Entry<Unit, MutablePair<UnitType, TilePosition>> u : gs.eco.workerBuild.entrySet()) {
                    if (u.getKey().equals(arg0.getBuildUnit()) && u.getValue().first == type) {
                        gs.eco.workerBuild.remove(u.getKey());
                        gs.eco.workerTask.put(u.getKey(), arg0);
                        gs.eco.deltaCash.first -= type.mineralPrice();
                        gs.eco.deltaCash.second -= type.gasPrice();
                        break;
                    }
                }
            }
        } catch (Throwable e) {
            System.err.println("onUnitMorph Exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onUnitDiscover(Unit arg0) {
        try {
            if (arg0 == null) return;
            ecgberht.bweb.BWEB.onUnitDiscover(arg0);
            if (arg0.getType().isResourceDepot()) {
                Player p = arg0.getPlayer();
                if (p != null && self.isEnemy(p)) gs.baseManager.onCreate(arg0);
            }
        } catch (Throwable e) {
            System.err.println("onUnitDiscover Exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onUnitEvade(Unit arg0) {
    }

    @Override
    public void onUnitHide(Unit arg0) {
    }

    @Override
    public void onUnitRenegade(Unit arg0) {
        try {
            if (arg0.getPlayer().equals(self)) gs.unitStorage.onUnitComplete(arg0);
        } catch (Throwable e) {
            System.err.println("onUnitRenegade Exception");
            e.printStackTrace();
        }
    }

    @Override
    public void onUnitShow(Unit arg0) {
        try {
            if (cherryVisDumper != null) cherryVisDumper.onUnitShow(arg0);
            if (arg0 == null) return;
            ecgberht.bweb.BWEB.onUnitDiscover(arg0);
            if (arg0.getType().isMineralField() || arg0.getType() == UnitType.Resource_Vespene_Geyser || arg0.getType().isSpecialBuilding() ||
                    arg0.getType().isCritter() || arg0.getType() == UnitType.Spell_Scanner_Sweep) return;
            UnitType type = arg0.getType();
            Player p = arg0.getPlayer();
            if (p != null && self.isEnemy(p)) {
                boolean isNewEnemy = !gs.unitStorage.getEnemyUnits().containsKey(arg0);
                gs.unitStorage.onUnitShow(arg0);
                if (arg0.getType().isResourceDepot()) gs.baseManager.onCreate(arg0);
                IntelligenceAgency.onShow(arg0, type);
                if (gs.enemyRace == Race.Unknown && getGs().getGame().enemies().size() == 1) {
                    gs.enemyRace = type.getRace();
                    if (gs.enemyRace == Race.Zerg && gs.getStrat().trainUnits.contains(UnitType.Terran_Firebat))
                        gs.maxBats = 3;
                }
                if (type.isBuilding() && isNewEnemy) {
                    gs.map.updateMap(arg0.getTilePosition(), type, false);
                }
            }
        } catch (Throwable e) {
            System.err.println("OnUnitShow Exception");
            e.printStackTrace();
        }

    }
}








