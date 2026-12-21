package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.Agents.VultureDropTactics;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.UpgradeType;
import org.openbw.bwapi4j.unit.*;


public class ChooseSituationalUnit extends BrainAction {

    public ChooseSituationalUnit(String name, GameState gh) {
        super(name, gh);
    }

    public static boolean shouldTrainIslandDropship(
            boolean isPureIslandMap,
            int islandBasesCount,
            int existingDropships,
            boolean urgentFirstVesselNeeded,
            int ownedLandCCs,
            boolean hasSafeUntakenLandBase,
            boolean underDefense,
            boolean enemyIsRushing) {
        if (islandBasesCount <= 0 || existingDropships > 0 || urgentFirstVesselNeeded) {
            return false;
        }
        if (isPureIslandMap) {
            return true;
        }
        return !underDefense && !enemyIsRushing && (ownedLandCCs >= 2 || !hasSafeUntakenLandBase);
    }

    @Override
    public BrainStatus execute() {
        try {
            // Dropships for island expansions OR offensive Vulture drops in Mech/BioMech
            int existingDropships = 0;
            for (Unit u : gameState.getGame().getUnits(gameState.getPlayer())) {
                if (!u.exists()) continue;
                if (u instanceof Dropship) existingDropships++;
            }
            boolean cloakOrSpellThreatEarly = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives,
                    UnitType.Protoss_Arbiter, UnitType.Protoss_Arbiter_Tribunal,
                    UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg,
                    UnitType.Zerg_Hive, UnitType.Zerg_Defiler_Mound, UnitType.Zerg_Defiler);
            int vesselCountEarly = Util.countUnitTypeSelf(UnitType.Terran_Science_Vessel);
            boolean urgentFirstVesselNeeded = cloakOrSpellThreatEarly && vesselCountEarly == 0;
            boolean wantIslandDropship = shouldTrainIslandDropship(
                    gameState.isPureIslandMap(),
                    gameState.islandBases.size(),
                    existingDropships,
                    urgentFirstVesselNeeded,
                    gameState.CCs.size(),
                    gameState.hasSafeUntakenLandBase(),
                    gameState.mil.defense,
                    IntelligenceAgency.enemyIsRushing());

            VultureDropTactics.TrainDropContext dropCtx = new VultureDropTactics.TrainDropContext();
            dropCtx.stratName = gameState.getStrat().name;
            dropCtx.completedCCs = Util.getNumberCCs();
            dropCtx.availableVultures = Util.countUnitTypeSelf(UnitType.Terran_Vulture);
            dropCtx.existingDropships = existingDropships;
            dropCtx.vesselCount = Util.countUnitTypeSelf(UnitType.Terran_Science_Vessel);
            dropCtx.enemyHasDarkTemplar = IntelligenceAgency.enemyHasType(UnitType.Protoss_Dark_Templar);
            dropCtx.underDefense = gameState.mil.defense;
            dropCtx.enemyIsRushing = IntelligenceAgency.enemyIsRushing();
            dropCtx.vultureSpeedOrMinesReady = gameState.getPlayer().getUpgradeLevel(UpgradeType.Ion_Thrusters) > 0
                    || gameState.getPlayer().hasResearched(TechType.Spider_Mines);
            boolean wantVultureDropship = VultureDropTactics.shouldTrainOffensiveDropship(dropCtx);

            boolean dropship = wantIslandDropship || wantVultureDropship;
            boolean tower = false;
            if (dropship && !gameState.getStrat().name.equals("2PortWraith")
                    && !gameState.getStrat().name.equals("TwoPortWraith")
                    && gameState.macro.canAffordUnit(gameState, UnitType.Terran_Dropship)
                    && !gameState.macro.shouldSaveGasForCriticalTech(gameState)) {
                for (ResearchingFacility u : gameState.tech.UBs) {
                    if (u instanceof ControlTower) {
                        tower = true;
                        break;
                    }
                }
                if (!tower) return BrainStatus.FAILURE;
                for (Starport s : gameState.tech.Ps) {
                    if (s.getAddon() != null && s.getAddon().isCompleted()
                            && gameState.macro.canFacilityTrainNow(gameState, s, UnitType.Terran_Dropship)) {
                        gameState.chosenUnit = UnitType.Terran_Dropship;
                        gameState.chosenTrainingFacility = s;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            // Testing dropships offensive drops
            /*if (Util.countUnitTypeSelf(UnitType.Terran_Dropship) > 0) return BrainStatus.FAILURE;

            for (ResearchingFacility u : ((GameState) gameState).tech.UBs) {
                if (u instanceof ControlTower) {
                    tower = true;
                    break;
                }
            }
            if (!tower) return BrainStatus.FAILURE;
            for (Starport s : ((GameState) gameState).tech.Ps) {
                if (s.getAddon() != null && s.getAddon().isCompleted() && !s.isTraining()) {
                    ((GameState) gameState).chosenUnit = UnitType.Terran_Dropship;
                    ((GameState) gameState).chosenBuilding = s;
                    return BrainStatus.SUCCESS;
                }
            }*/

            // Testing Valkyries
            if (gameState.maxValkyries > 0 && Util.countUnitTypeSelf(UnitType.Terran_Valkyrie) < gameState.maxValkyries) {
                boolean armory = false;
                for (ResearchingFacility u : gameState.tech.UBs) {
                    if (u instanceof Armory) {
                        armory = true;
                        break;
                    }
                }
                if (armory
                        && gameState.macro.canAffordUnit(gameState, UnitType.Terran_Valkyrie)
                        && !gameState.macro.shouldSaveGasForCriticalTech(gameState)) {
                    for (Starport s : gameState.tech.Ps) {
                        if (s.getAddon() != null && s.getAddon().isCompleted()
                                && gameState.macro.canFacilityTrainNow(gameState, s, UnitType.Terran_Valkyrie)) {
                            gameState.chosenUnit = UnitType.Terran_Valkyrie;
                            gameState.chosenTrainingFacility = s;
                            return BrainStatus.SUCCESS;
                        }
                    }
                }
            }
            
            // Science Vessels: urgent detection & spell counter against DTs, Lurkers, Arbiters, Hive, and Defilers
            boolean urgentDetectionOrSpellThreat = IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives,
                    UnitType.Protoss_Arbiter, UnitType.Protoss_Arbiter_Tribunal,
                    UnitType.Zerg_Lurker, UnitType.Zerg_Lurker_Egg,
                    UnitType.Zerg_Hive, UnitType.Zerg_Defiler_Mound, UnitType.Zerg_Defiler);
            int vesselCount = Util.countUnitTypeSelf(UnitType.Terran_Science_Vessel);
            int targetMaxVessels = urgentDetectionOrSpellThreat ? Math.max(2, gameState.maxVessels) : gameState.maxVessels;
            if (vesselCount >= targetMaxVessels || gameState.eco.workerMining.isEmpty())
                return BrainStatus.FAILURE;
            if (!urgentDetectionOrSpellThreat && vesselCount > 0 && !gameState.needToAttack())
                return BrainStatus.FAILURE;
            String strat = gameState.getStrat().name;
            if (!urgentDetectionOrSpellThreat && (strat.equals("FullMech") || strat.equals("MechGreedyFE"))
                    && Util.getNumberCCs() + (int) gameState.eco.workerTask.values().stream().filter(u -> u instanceof CommandCenter).count() < 3)
                return BrainStatus.FAILURE;
            tower = false;
            boolean science = false;
            for (ResearchingFacility u : gameState.tech.UBs) {
                if (u instanceof ControlTower) tower = true;
                else if (u instanceof ScienceFacility) science = true;
                if (science && tower) break;
            }
            if (!tower || !science) return BrainStatus.FAILURE;
            if (!(urgentDetectionOrSpellThreat && vesselCount == 0) && gameState.macro.shouldSaveGasForCriticalTech(gameState))
                return BrainStatus.FAILURE;
            for (Starport s : gameState.tech.Ps) {
                if (s.getAddon() != null && s.getAddon().isCompleted()
                        && gameState.macro.canFacilityTrainNow(gameState, s, UnitType.Terran_Science_Vessel)) {
                    if (!gameState.macro.canAffordUnit(gameState, UnitType.Terran_Science_Vessel)) {
                        return BrainStatus.FAILURE;
                    }
                    gameState.chosenUnit = UnitType.Terran_Science_Vessel;
                    gameState.chosenTrainingFacility = s;
                    return BrainStatus.SUCCESS;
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







