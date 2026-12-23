package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.Util.Util;
import ecgberht.brain.*;

import ecgberht.BehaviourTrees.Build.ChoosePosition;
import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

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
            if (gameState.getStrat().name.equals("VultureRush") && (gameState.tech.Fs.size() < 2 || gameState.tech.UBs.stream().anyMatch(u -> u.getType() == UnitType.Terran_Machine_Shop)))
                return BrainStatus.FAILURE;
            if (gameState.getStrat().name.equals("TheNitekat") && (gameState.tech.Fs.size() > 1 || gameState.tech.UBs.stream().anyMatch(u -> u.getType() == UnitType.Terran_Machine_Shop)))
                return BrainStatus.FAILURE;
            if (urgentOnly) {
                boolean hasAnyShop = gameState.tech.Fs.stream().anyMatch(f -> f.getAddon() != null || Util.isBuildingAddon(f));
                if (hasAnyShop) return BrainStatus.FAILURE;
            }
            if (!gameState.tech.Fs.isEmpty() && gameState.macro.shouldBuildMachineShop(gameState.macro.buildContext(gameState))) {
                for (Unit c : gameState.tech.Fs) {
                    if (c.exists() && !c.isFlying() && !c.isTraining() && !Util.isBuildingAddon(c) && c.getAddon() == null) {
                        TilePosition addonTile = new TilePosition(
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






