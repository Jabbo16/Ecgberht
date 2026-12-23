package ecgberht.BehaviourTrees.tech.buildingLot;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.Unit;
import bwapi.UnitType;

public class ChooseBuildingLot extends BrainAction {

    public ChooseBuildingLot(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            gameState.tech.chosenBuildingLot = null;
            Unit savedTurret = null;
            for (Unit b : gameState.tech.buildingLot) {
                if (!b.isUnderAttack()) {
                    if (b.getType() == UnitType.Terran_Bunker) {
                        gameState.tech.chosenBuildingLot = b;
                        return BrainStatus.SUCCESS;
                    }
                    if (b.getType() == UnitType.Terran_Missile_Turret) savedTurret = b;
                    gameState.tech.chosenBuildingLot = b;
                }
            }
            if (savedTurret != null) {
                gameState.tech.chosenBuildingLot = savedTurret;
                return BrainStatus.SUCCESS;
            }
            if (gameState.tech.chosenBuildingLot != null) return BrainStatus.SUCCESS;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






