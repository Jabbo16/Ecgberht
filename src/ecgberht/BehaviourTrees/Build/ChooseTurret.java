package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.MutablePair;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.UnitType;
import org.openbw.bwapi4j.unit.Building;
import org.openbw.bwapi4j.unit.EngineeringBay;
import org.openbw.bwapi4j.unit.MissileTurret;
import org.openbw.bwapi4j.unit.ResearchingFacility;

public class ChooseTurret extends BrainAction {

    private final boolean urgentOnly;

    public ChooseTurret(String name, GameState gh) {
        this(name, gh, false);
    }

    public ChooseTurret(String name, GameState gh, boolean urgentOnly) {
        super(name, gh);
        this.urgentOnly = urgentOnly;
    }

    public static int computeRequiredTurrets(
            int numBases,
            boolean hasAirOrCloakThreat,
            boolean hasConfirmedAirThreat,
            boolean reachedArmyForTurret) {
        int bases = Math.max(1, numBases);
        if (hasConfirmedAirThreat) {
            return Math.max(3, bases * 3);
        }
        if (hasAirOrCloakThreat) {
            return Math.max(2, bases * 2);
        }
        return reachedArmyForTurret ? 1 : 0;
    }

    @Override
    public BrainStatus execute() {
        try {
            boolean hasConfirmedAir = IntelligenceAgency.enemyHasType(
                    UnitType.Zerg_Spire, UnitType.Zerg_Mutalisk, UnitType.Zerg_Guardian,
                    UnitType.Terran_Starport, UnitType.Terran_Wraith, UnitType.Terran_Battlecruiser,
                    UnitType.Protoss_Stargate, UnitType.Protoss_Carrier, UnitType.Protoss_Scout, UnitType.Protoss_Arbiter);
            boolean hasThreat = hasConfirmedAir
                    || IntelligenceAgency.enemyHasAirOrCloakedThreats()
                    || IntelligenceAgency.enemyHasType(UnitType.Zerg_Lurker, UnitType.Protoss_Dark_Templar);

            if (urgentOnly && !hasThreat) {
                return BrainStatus.FAILURE;
            }
            int establishedBases = 0;
            for (ecgberht.BaseManager.Garrison b : gameState.baseManager.getMyBases()) {
                if (b != null && b.depot != null && b.depot.exists()
                        && (b.depot.isCompleted() || b.depot.getRemainingBuildTime() <= 24 * 18)) {
                    establishedBases++;
                }
            }
            int requiredTurrets = computeRequiredTurrets(
                    Math.max(1, establishedBases),
                    hasThreat,
                    hasConfirmedAir,
                    gameState.getArmySize() >= gameState.getStrat().armyForTurret);

            if (requiredTurrets == 0) {
                return BrainStatus.FAILURE;
            }

            boolean tech = false;
            for (ResearchingFacility ub : gameState.tech.UBs) {
                if (ub instanceof EngineeringBay) {
                    tech = true;
                    break;
                }
            }

            if (tech && gameState.tech.Ts.size() < requiredTurrets) {
                int building = 0;
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Missile_Turret) building++;
                }
                for (Building w : gameState.eco.workerTask.values()) {
                    if (w instanceof MissileTurret) building++;
                }
                for (Building w : gameState.tech.buildingLot) {
                    if (w instanceof MissileTurret) building++;
                }

                if (gameState.tech.Ts.size() + building < requiredTurrets) {
                    gameState.chosenToBuild = UnitType.Terran_Missile_Turret;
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
