package ecgberht.BehaviourTrees.AddonBuild;
import ecgberht.brain.*;

import ecgberht.BehaviourTrees.Build.ChoosePosition;
import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.Util;
import ecgberht.brain.BrainStatus;
import ecgberht.brain.BrainAction;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

public class ChooseComsatStation extends BrainAction {

    private final boolean urgentOnly;

    public ChooseComsatStation(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseComsatStation(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    /**
     * Pure gate for urgent ComSat construction:
     * - Under cloaked/air threat (DT, Templar Archives, Lurker, etc.), allow urgent ComSats on ALL CCs
     *   so scan energy doubles during sustained cloaked attacks.
     * - Otherwise build our 1st ComSat urgently once we have >= 16 SCVs.
     */
    public static boolean shouldAllowUrgentComsat(
            boolean hasAnyComsat,
            boolean urgentDetection,
            int scvCount) {
        if (urgentDetection) return true;
        return !hasAnyComsat && scvCount >= 16;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean urgentDetection = IntelligenceAgency.enemyHasAirOrCloakedThreats()
                    || IntelligenceAgency.enemyHasType(
                            UnitType.Zerg_Lurker, UnitType.Protoss_Dark_Templar, UnitType.Protoss_Templar_Archives);
            boolean hasAnyComsat = !gameState.tech.CSs.isEmpty()
                    || gameState.CCs.values().stream().anyMatch(c -> c.getAddon() != null || Util.isBuildingAddon(c));
            if (urgentOnly && !shouldAllowUrgentComsat(
                    hasAnyComsat, urgentDetection, Util.countUnitTypeSelf(UnitType.Terran_SCV))) {
                gameState.tech.chosenBuildingAddon = null;
                gameState.chosenAddon = null;
                return BrainStatus.FAILURE;
            }
            // Never let Siege/Stim gas-saving delay our very first ComSat Station (50g)
            if (!urgentDetection && hasAnyComsat && gameState.macro.shouldSaveGasForCriticalTech(gameState)) {
                gameState.tech.chosenBuildingAddon = null;
                gameState.chosenAddon = null;
                return BrainStatus.FAILURE;
            }
            if (!gameState.CCs.isEmpty()) {
                for (Unit c : gameState.CCs.values()) {
                    if (c.exists() && !c.isFlying() && !c.isTraining() && !Util.isBuildingAddon(c) && c.getAddon() == null) {
                        TilePosition addonTile = new TilePosition(
                                c.getTilePosition().getX() + c.getType().tileWidth(),
                                c.getTilePosition().getY() + c.getType().tileHeight() - 2);
                        if (!gameState.getGame().canBuildHere(addonTile, UnitType.Terran_Comsat_Station)) continue;
                        if (!ChoosePosition.isTileSafeFromEnemyGround(gameState, addonTile, UnitType.Terran_Comsat_Station)) continue;
                        for (Unit u : gameState.tech.UBs) {
                            if (u.getType() == UnitType.Terran_Academy) {
                                gameState.tech.chosenBuildingAddon = c;
                                gameState.chosenAddon = UnitType.Terran_Comsat_Station;
                                return BrainStatus.SUCCESS;
                            }
                        }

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






