package ecgberht.BehaviourTrees.Upgrade;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.type.UpgradeType;
import org.openbw.bwapi4j.unit.MachineShop;
import org.openbw.bwapi4j.unit.ResearchingFacility;

public class ChooseCharonBoosters extends BrainAction {

    public ChooseCharonBoosters(String name, GameState gh) {
        super(name, gh);
    }

    /**
     * Promote Charon Boosters to the urgent upgrade tree once we have at least 2 Goliaths
     * and the opponent has confirmed air units/tech so it isn't blocked by secondary tech delays.
     */
    public static boolean shouldUrgentCharonBoosters(
            boolean stratWantsCharon,
            int goliathCount,
            boolean enemyHasConfirmedAirThreat) {
        return stratWantsCharon && goliathCount >= 2 && enemyHasConfirmedAirThreat;
    }

    public static boolean hasConfirmedAirThreat() {
        return IntelligenceAgency.enemyHasType(
                UnitType.Zerg_Spire, UnitType.Zerg_Greater_Spire, UnitType.Zerg_Mutalisk, UnitType.Zerg_Guardian,
                UnitType.Protoss_Stargate, UnitType.Protoss_Fleet_Beacon, UnitType.Protoss_Carrier,
                UnitType.Protoss_Scout, UnitType.Protoss_Arbiter, UnitType.Protoss_Corsair, UnitType.Protoss_Shuttle,
                UnitType.Terran_Wraith, UnitType.Terran_Battlecruiser, UnitType.Terran_Valkyrie, UnitType.Terran_Dropship);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.tech.UBs.isEmpty() || !gameState.getStrat().trainUnits.contains(UnitType.Terran_Goliath)
                    || gameState.maxGoliaths == 0
                    || ecgberht.Util.Util.countUnitTypeSelf(UnitType.Terran_Goliath) == 0) {
                return BrainStatus.FAILURE;
            }
            for (ResearchingFacility u : gameState.tech.UBs) {
                if (!(u instanceof MachineShop)) continue;
                if (gameState.getPlayer().getUpgradeLevel(UpgradeType.Charon_Boosters) < 1 && u.canUpgrade(UpgradeType.Charon_Boosters) && !u.isResearching() && !u.isUpgrading()) {
                    gameState.tech.chosenUnitUpgrader = u;
                    gameState.chosenUpgrade = UpgradeType.Charon_Boosters;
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






