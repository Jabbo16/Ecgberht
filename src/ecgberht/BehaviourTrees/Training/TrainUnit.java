package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.TrainingFacility;

public class TrainUnit extends BrainAction {

    public TrainUnit(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.chosenUnit == UnitType.None || gameState.chosenTrainingFacility == null) return BrainStatus.FAILURE;
            TrainingFacility chosen = gameState.chosenTrainingFacility;
            UnitType toTrain = gameState.chosenUnit;
            if (gameState.getStrat().name.equals("ProxyBBS")) {
                if (Util.countBuildingAll(UnitType.Terran_Barracks) == 2 &&
                        Util.countBuildingAll(UnitType.Terran_Supply_Depot) == 0) {
                    gameState.chosenTrainingFacility = null;
                    gameState.chosenUnit = UnitType.None;
                    return BrainStatus.FAILURE;
                }
                if (gameState.getSupply() >= toTrain.supplyRequired()) {
                    if (chosen.train(toTrain)) {
                        gameState.eco.recordFrameSpend(toTrain.mineralPrice(), toTrain.gasPrice());
                        gameState.macro.recordFacilityTrainOrder(chosen.getId(), gameState.frameCount);
                        gameState.chosenTrainingFacility = null;
                        gameState.chosenUnit = UnitType.None;
                        return BrainStatus.SUCCESS;
                    }
                    gameState.chosenTrainingFacility = null;
                    gameState.chosenUnit = UnitType.None;
                    return BrainStatus.FAILURE;
                }
            }
            if (gameState.getStrat().name.equals("ProxyEightRax")) {
                if (Util.countBuildingAll(UnitType.Terran_Barracks) == 0 &&
                        gameState.supplyMan.getSupplyUsed() >= 16) {
                    gameState.chosenTrainingFacility = null;
                    gameState.chosenUnit = UnitType.None;
                    return BrainStatus.FAILURE;
                }
                if (gameState.getSupply() >= toTrain.supplyRequired()) {
                    if (chosen.train(toTrain)) {
                        gameState.eco.recordFrameSpend(toTrain.mineralPrice(), toTrain.gasPrice());
                        gameState.macro.recordFacilityTrainOrder(chosen.getId(), gameState.frameCount);
                        gameState.chosenTrainingFacility = null;
                        gameState.chosenUnit = UnitType.None;
                        return BrainStatus.SUCCESS;
                    }
                    gameState.chosenTrainingFacility = null;
                    gameState.chosenUnit = UnitType.None;
                    return BrainStatus.FAILURE;
                }
            }
            int availMinerals = gameState.macro.getAvailableMinerals(gameState);
            boolean blockForSupply = ecgberht.Modules.MacroManager.shouldBlockTrainingForSupply(
                    gameState.getSupply(),
                    toTrain.supplyRequired(),
                    gameState.checkSupply(),
                    gameState.getPlayer().supplyTotal(),
                    availMinerals,
                    toTrain.mineralPrice());
            if (!blockForSupply) {
                if (gameState.chosenToBuild == UnitType.Terran_Command_Center
                        && availMinerals < UnitType.Terran_Command_Center.mineralPrice() + toTrain.mineralPrice()
                        && gameState.macro.shouldPauseTrainingForExpand(gameState.macro.buildContext(gameState))) {
                    boolean found = false;
                    for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                        if (w.first == UnitType.Terran_Command_Center) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        gameState.chosenTrainingFacility = null;
                        gameState.chosenUnit = UnitType.None;
                        return BrainStatus.FAILURE;
                    }
                }
                if (chosen.train(toTrain)) {
                    gameState.eco.recordFrameSpend(toTrain.mineralPrice(), toTrain.gasPrice());
                    gameState.macro.recordFacilityTrainOrder(chosen.getId(), gameState.frameCount);
                    gameState.chosenTrainingFacility = null;
                    gameState.chosenUnit = UnitType.None;
                    return BrainStatus.SUCCESS;
                }
            }
            gameState.chosenTrainingFacility = null;
            gameState.chosenUnit = UnitType.None;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






