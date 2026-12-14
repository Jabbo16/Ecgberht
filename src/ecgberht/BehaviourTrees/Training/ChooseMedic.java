package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Academy;
import org.openbw.bwapi4j.unit.Barracks;
import org.openbw.bwapi4j.unit.ResearchingFacility;

import java.util.Set;


public class ChooseMedic extends BrainAction {

    public static final int MAX_ALIVE_MEDICS = 14;

    public ChooseMedic(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Enforces both a 1:4 Medic-to-free-Marine ratio and a hard cap of 14 alive Medics
     * so long TvZ bio games never drain 900+ gas into excess Medics at the expense of Tanks/upgrades.
     */
    public static boolean canTrainMoreMedics(int aliveMedics, int aliveMarines, int bunkeredMarines) {
        if (aliveMedics >= MAX_ALIVE_MEDICS) return false;
        int freeMarines = Math.max(0, aliveMarines - Math.max(0, bunkeredMarines));
        return aliveMedics * 4 < freeMarines;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.UBs.isEmpty()
                    || !gameState.macro.canAffordUnit(gameState, UnitType.Terran_Medic)
                    || gameState.macro.shouldSaveGasForCriticalTech(gameState)) return BrainStatus.FAILURE;
            String strat = gameState.getStrat().name;
            boolean wantsTanks = gameState.getStrat().trainUnits.contains(UnitType.Terran_Siege_Tank_Tank_Mode);
            boolean hasIdleTankFactory = wantsTanks && gameState.tech.Fs.stream().anyMatch(
                    f -> gameState.macro.canFacilityTrainNow(gameState, f, UnitType.Terran_Siege_Tank_Tank_Mode));
            int totalTanks = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
            int marines = Util.countUnitTypeSelf(UnitType.Terran_Marine);
            if (ecgberht.Modules.MacroManager.shouldYieldBioForTank(
                    wantsTanks,
                    hasIdleTankFactory,
                    false,
                    ecgberht.Modules.MacroManager.canTrainTankByRatio(strat, totalTanks, marines),
                    gameState.macro.getAvailableMinerals(gameState),
                    gameState.macro.getAvailableGas(gameState),
                    marines,
                    gameState.mil.defense)) {
                return BrainStatus.FAILURE;
            }
            else {
                for (ResearchingFacility u : gameState.tech.UBs) {
                    if (u instanceof Academy) {
                        int marine_count = 0;
                        if (!gameState.tech.DBs.isEmpty()) {
                            marine_count = gameState.tech.DBs.values().stream().mapToInt(Set::size).sum();
                        }
                        if (!gameState.tech.MBs.isEmpty()
                                && canTrainMoreMedics(
                                        Util.countUnitTypeSelf(UnitType.Terran_Medic),
                                        Util.countUnitTypeSelf(UnitType.Terran_Marine),
                                        marine_count)) {
                            for (Barracks b : gameState.tech.MBs) {
                                if (!gameState.mil.agents.containsKey(b)
                                        && gameState.macro.canFacilityTrainNow(gameState, b, UnitType.Terran_Medic)) {
                                    gameState.chosenUnit = UnitType.Terran_Medic;
                                    gameState.chosenTrainingFacility = b;
                                    return BrainStatus.SUCCESS;
                                }
                            }
                        }
                        break;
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






