package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.brain.*;

import ecgberht.BehaviourTrees.Build.ChoosePosition;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Factory;
import org.openbw.bwapi4j.unit.MachineShop;

public class ChooseMachineShop extends BrainAction {

    private final boolean urgentOnly;

    public ChooseMachineShop(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseMachineShop(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    @Override
    public BrainStatus execute() {
        try {
            if (gameState.getStrat().name.equals("VultureRush") && (gameState.tech.Fs.size() < 2 || gameState.tech.UBs.stream().anyMatch(u -> u instanceof MachineShop)))
                return BrainStatus.FAILURE;
            if (gameState.getStrat().name.equals("TheNitekat") && (gameState.tech.Fs.size() > 1 || gameState.tech.UBs.stream().anyMatch(u -> u instanceof MachineShop)))
                return BrainStatus.FAILURE;
            if (urgentOnly) {
                boolean hasAnyShop = gameState.tech.Fs.stream().anyMatch(f -> f.getAddon() != null || f.isBuildingAddon());
                if (hasAnyShop) return BrainStatus.FAILURE;
            }
            if (!gameState.tech.Fs.isEmpty() && gameState.macro.shouldBuildMachineShop(gameState.macro.buildContext(gameState))) {
                for (Factory c : gameState.tech.Fs) {
                    if (c.exists() && !c.isFlying() && !c.isTraining() && !c.isBuildingAddon() && c.getAddon() == null) {
                        org.openbw.bwapi4j.TilePosition addonTile = new org.openbw.bwapi4j.TilePosition(
                                c.getTilePosition().getX() + c.getType().tileWidth(),
                                c.getTilePosition().getY() + c.getType().tileHeight() - 2);
                        if (!gameState.getGame().canBuildHere(addonTile, UnitType.Terran_Machine_Shop)) continue;
                        if (!ChoosePosition.isTileSafeFromEnemyGround(gameState, addonTile, UnitType.Terran_Machine_Shop)) continue;
                        gameState.tech.chosenBuildingAddon = c;
                        gameState.chosenAddon = UnitType.Terran_Machine_Shop;
                        return BrainStatus.SUCCESS;
                    }
                }
            }
            gameState.tech.chosenBuildingAddon = null;
            gameState.chosenAddon = null;
            return BrainStatus.FAILURE;
        } catch (Exception e) {
            System.err.println(this.getClass().getSimpleName());
            e.printStackTrace();
            return BrainStatus.ERROR;
        }
    }
}






