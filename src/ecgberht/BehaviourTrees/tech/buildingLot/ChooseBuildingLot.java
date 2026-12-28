package ecgberht.BehaviourTrees.tech.buildingLot;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;
import ecgberht.Util.ThreatMap;

public class ChooseBuildingLot extends BrainAction {

    public ChooseBuildingLot(String name, GameState gh) {
        super(name, gh);
    }

    /** Builders die one after another under fire, so only the types that we need most do not wait. */
    public static boolean waitsForSafety(UnitType building, TilePosition site, ThreatMap threats, int buildersLost) {
        if (threats == null
                || (building == UnitType.Terran_Bunker || building == UnitType.Terran_Barracks) && buildersLost < 2
                || building == UnitType.Terran_Missile_Turret || building == UnitType.Terran_Supply_Depot) return false;
        for (int x = site.getX() - SAFE_TILES; x < site.getX() + building.tileWidth() + SAFE_TILES; x++) {
            for (int y = site.getY() - SAFE_TILES; y < site.getY() + building.tileHeight() + SAFE_TILES; y++) {
                if (!threats.inBounds(x, y)) continue;
                boolean onSite = x >= site.getX() && x < site.getX() + building.tileWidth()
                        && y >= site.getY() && y < site.getY() + building.tileHeight();
                double farThreat = onSite ? 0 : threats.getStaticGroundThreat(x, y);
                if (threats.getGroundThreat(x, y) > farThreat) return true;
            }
        }
        return false;
    }

    /** Mutalisks and Vultures come back before the builder finishes, but a far Cannon never does. */
    private static final int SAFE_TILES = 6;

    @Override
    public BrainStatus execute() {
        try {
            gameState.tech.chosenBuildingLot = null;
            Unit savedTurret = null;
            for (Unit b : gameState.tech.buildingLot) {
                if (!b.isUnderAttack() && !waitsForSafety(b.getType(), b.getTilePosition(), gameState.threatMap,
                        gameState.tech.buildersLost.getOrDefault(b, 0))) {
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






