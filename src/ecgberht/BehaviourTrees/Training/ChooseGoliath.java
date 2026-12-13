package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Armory;
import org.openbw.bwapi4j.unit.Factory;
import org.openbw.bwapi4j.unit.Unit;

public class ChooseGoliath extends BrainAction {

    public ChooseGoliath(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Decide whether to train a Goliath right now, protecting Machine Shop Factories for Siege Tanks
     * unless the enemy has active air threats or we have surplus gas/no addon-free Factory available.
     */
    public static boolean shouldTrainGoliath(
            int goliathCount,
            int maxGoliaths,
            int tankCount,
            boolean hasAddonFreeFactory,
            boolean enemyHasAirThreat,
            int availGas) {
        return shouldTrainGoliath(goliathCount, maxGoliaths, tankCount, hasAddonFreeFactory, enemyHasAirThreat, availGas, false);
    }

    public static boolean shouldTrainGoliath(
            int goliathCount,
            int maxGoliaths,
            int tankCount,
            boolean hasAddonFreeFactory,
            boolean enemyHasAirThreat,
            int availGas,
            boolean isBioMech) {
        if (goliathCount >= maxGoliaths) return false;
        if (enemyHasAirThreat) return true;
        // In BioMech strategies, only build Goliaths to counter air threats (Carriers, Mutas, BCs, etc.)
        if (isBioMech) return false;
        // Without air threats, never steal a Machine Shop Factory from Siege Tank production unless tank mass is solid or gas is abundant
        if (!hasAddonFreeFactory && tankCount < 6 && availGas < 250) return false;
        return goliathCount < Math.max(2, tankCount);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.UBs.stream().filter(unit -> unit instanceof Armory).count() < 1
                    || !gameState.macro.canAffordUnit(gameState, UnitType.Terran_Goliath)
                    || gameState.macro.shouldSaveGasForCriticalTech(gameState)) return BrainStatus.FAILURE;
            int count = 0;
            for (Unit u : gameState.getGame().getUnits(gameState.getPlayer())) {
                if (!u.exists()) continue;
                if (u.getType() == UnitType.Terran_Goliath) count++;
                if (count >= gameState.maxGoliaths) return BrainStatus.FAILURE;
            }
            if (gameState.tech.Fs.isEmpty()) return BrainStatus.FAILURE;

            Factory addonFreeIdle = null;
            Factory anyIdle = null;
            for (Factory b : gameState.tech.Fs) {
                if (gameState.macro.canFacilityTrainNow(gameState, b, UnitType.Terran_Goliath)) {
                    if (b.getAddon() == null && addonFreeIdle == null) addonFreeIdle = b;
                    if (anyIdle == null) anyIdle = b;
                }
            }
            if (anyIdle == null) return BrainStatus.FAILURE;

            boolean enemyAir = IntelligenceAgency.enemyHasType(
                    UnitType.Zerg_Mutalisk, UnitType.Zerg_Guardian, UnitType.Zerg_Spire,
                    UnitType.Protoss_Stargate, UnitType.Protoss_Fleet_Beacon,
                    UnitType.Protoss_Carrier, UnitType.Protoss_Scout, UnitType.Protoss_Arbiter, UnitType.Protoss_Shuttle,
                    UnitType.Terran_Wraith, UnitType.Terran_Battlecruiser, UnitType.Terran_Dropship);
            int tanks = Util.countUnitTypeSelf(UnitType.Terran_Siege_Tank_Tank_Mode);
            boolean isBioMech = gameState.getStrat().name.contains("BioMech");
            if (!shouldTrainGoliath(
                    count, gameState.maxGoliaths, tanks, addonFreeIdle != null,
                    enemyAir, gameState.macro.getAvailableGas(gameState), isBioMech)) {
                return BrainStatus.FAILURE;
            }
            gameState.chosenUnit = UnitType.Terran_Goliath;
            gameState.chosenTrainingFacility = addonFreeIdle != null ? addonFreeIdle : anyIdle;
            return BrainStatus.SUCCESS;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}
