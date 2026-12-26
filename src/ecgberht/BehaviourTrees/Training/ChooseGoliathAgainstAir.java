package ecgberht.BehaviourTrees.Training;

import bwapi.UnitType;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.brain.BrainStatus;

/** Goes before the Tanks, which would take all the supply while flyers that they cannot hit kill them. */
public class ChooseGoliathAgainstAir extends ChooseGoliath {

    public ChooseGoliathAgainstAir(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        boolean armedFlyers = IntelligenceAgency.enemyHasType(UnitType.Terran_Wraith, UnitType.Terran_Battlecruiser,
                UnitType.Zerg_Mutalisk, UnitType.Zerg_Guardian, UnitType.Protoss_Scout, UnitType.Protoss_Carrier);
        return armedFlyers ? super.execute() : BrainStatus.FAILURE;
    }
}
