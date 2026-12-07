package ecgberht.BehaviourTrees.Training;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Academy;

public class ChooseNothingTrain extends BrainAction {

    public ChooseNothingTrain(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            int availMinerals = gameState.macro.getAvailableMinerals(gameState);
            int availGas = gameState.macro.getAvailableGas(gameState);
            // Bio Builds and no Stim: only pause 0-gas production if Academy is idle, gas is ready/close, and not under defense
            boolean stim = gameState.getStrat().techToResearch.contains(TechType.Stim_Packs);
            if (ecgberht.Modules.MacroManager.shouldPauseForCriticalTech(
                    stim,
                    gameState.getPlayer().hasResearched(TechType.Stim_Packs),
                    gameState.getPlayer().isResearching(TechType.Stim_Packs),
                    gameState.macro.hasIdleAcademy(gameState),
                    gameState.macro.hasGasIncomeOrGas(gameState, TechType.Stim_Packs.gasPrice()),
                    availMinerals,
                    availGas,
                    TechType.Stim_Packs.mineralPrice(),
                    TechType.Stim_Packs.gasPrice(),
                    gameState.mil.defense)) {
                gameState.chosenUnit = UnitType.None;
                return BrainStatus.SUCCESS;
            }
            // Mech/BioMech builds and no siege: pause 0-gas production if MachineShop is idle, gas is ready/close, and not under defense
            boolean idleShop = gameState.macro.hasIdleMachineShop(gameState);
            boolean siege = ecgberht.Modules.MacroManager.shouldConsiderSiegeModeSaving(
                    gameState.getStrat().techToResearch.contains(TechType.Tank_Siege_Mode),
                    Util.getNumberCCs(),
                    idleShop);
            if (ecgberht.Modules.MacroManager.shouldPauseForCriticalTech(
                    siege,
                    gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode),
                    gameState.getPlayer().isResearching(TechType.Tank_Siege_Mode),
                    idleShop,
                    gameState.macro.hasGasIncomeOrGas(gameState, TechType.Tank_Siege_Mode.gasPrice()),
                    availMinerals,
                    availGas,
                    TechType.Tank_Siege_Mode.mineralPrice(),
                    TechType.Tank_Siege_Mode.gasPrice(),
                    gameState.mil.defense)) {
                gameState.chosenUnit = UnitType.None;
                return BrainStatus.SUCCESS;
            }
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }

}






