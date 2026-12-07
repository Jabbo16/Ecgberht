package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Academy;

public class ChooseNothingBuilding extends BrainAction {

    public ChooseNothingBuilding(String name, GameState gh) {
        super(name, gh);
    }

    @Override
    public BrainStatus execute() {
        try {
            int availMinerals = gameState.macro.getAvailableMinerals(gameState);
            int availGas = gameState.macro.getAvailableGas(gameState);
            // Bio Builds and no Stim (never block buildings if we have no refinery or already have large mineral surplus)
            boolean stim = gameState.getStrat().techToResearch.contains(TechType.Stim_Packs);
            if (stim && !gameState.getPlayer().hasResearched(TechType.Stim_Packs)
                    && !gameState.getPlayer().isResearching(TechType.Stim_Packs)
                    && gameState.macro.hasIdleAcademy(gameState)
                    && gameState.macro.hasGasIncomeOrGas(gameState, TechType.Stim_Packs.gasPrice())
                    && availGas >= TechType.Stim_Packs.gasPrice() - 40
                    && availMinerals < TechType.Stim_Packs.mineralPrice() + 150) {
                gameState.chosenToBuild = UnitType.None;
                return BrainStatus.SUCCESS;
            }
            // Mech/BioMech builds and no siege (never block buildings if we have no refinery or already have large mineral surplus)
            boolean idleShop = gameState.macro.hasIdleMachineShop(gameState);
            boolean siege = ecgberht.Modules.MacroManager.shouldConsiderSiegeModeSaving(
                    gameState.getStrat().techToResearch.contains(TechType.Tank_Siege_Mode),
                    Util.getNumberCCs(),
                    idleShop);
            if (siege
                    && !gameState.getPlayer().hasResearched(TechType.Tank_Siege_Mode)
                    && !gameState.getPlayer().isResearching(TechType.Tank_Siege_Mode)
                    && idleShop
                    && gameState.macro.hasGasIncomeOrGas(gameState, TechType.Tank_Siege_Mode.gasPrice())
                    && availGas >= TechType.Tank_Siege_Mode.gasPrice() - 40
                    && availMinerals < TechType.Tank_Siege_Mode.mineralPrice() + 150) {
                gameState.chosenToBuild = UnitType.None;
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






