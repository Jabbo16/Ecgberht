package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.*;

public class ChooseFireBat extends BrainAction {

    private int lastQueuedFrame = -100;

    public ChooseFireBat(String name, GameState gh) {
        super(name, gh);
    }

    public static boolean shouldSkipFirebatsAgainstAir(boolean enemyHasMutasOrSpire, int enemyZerglings) {
        return enemyHasMutasOrSpire && enemyZerglings < 8;
    }

    public static boolean shouldSkipFirebatsAgainstAir(
            boolean enemyHasMutasOrSpire, int enemyZerglings, int enemyMutalisks) {
        return enemyMutalisks >= 4 || (enemyHasMutasOrSpire && enemyZerglings < 16);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.enemyRace != Race.Zerg || gameState.tech.UBs.isEmpty()
                    || gameState.maxBats <= 0
                    || !gameState.macro.canAffordUnit(gameState, UnitType.Terran_Firebat)
                    || gameState.macro.shouldSaveGasForCriticalTech(gameState)) return BrainStatus.FAILURE;
            boolean enemyMutasOrSpire = ecgberht.IntelligenceAgency.enemyHasType(
                    UnitType.Zerg_Mutalisk, UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire);
            int enemyLings = ecgberht.IntelligenceAgency.getNumberEnemyType(UnitType.Zerg_Zergling);
            int enemyMutas = ecgberht.IntelligenceAgency.getNumberEnemyType(UnitType.Zerg_Mutalisk);
            if (shouldSkipFirebatsAgainstAir(enemyMutasOrSpire, enemyLings, enemyMutas)) return BrainStatus.FAILURE;
            int latencyGuard = Math.max(4, gameState.getIH().getRemainingLatencyFrames() + 2);
            if (gameState.frameCount - lastQueuedFrame < latencyGuard) return BrainStatus.FAILURE;
            int marines = Util.countUnitTypeSelf(UnitType.Terran_Marine);
            if (marines >= 4) {
                for (ResearchingFacility r : gameState.tech.UBs) {
                    if (r instanceof Academy) {
                        int count = 0;
                        for (Unit u : gameState.getGame().getUnits(gameState.getPlayer())) {
                            if (!u.exists()) continue;
                            if (u instanceof Firebat) count++;
                        }
                        if (count >= gameState.maxBats || count * 4 >= marines || (enemyMutasOrSpire && count >= 2)) {
                            return BrainStatus.FAILURE;
                        }
                        for (Barracks b : gameState.tech.MBs) {
                            if (!gameState.mil.agents.containsKey(b)
                                    && gameState.macro.canFacilityTrainNow(gameState, b, UnitType.Terran_Firebat)) {
                                gameState.chosenUnit = UnitType.Terran_Firebat;
                                gameState.chosenTrainingFacility = b;
                                lastQueuedFrame = gameState.frameCount;
                                return BrainStatus.SUCCESS;
                            }
                        }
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






