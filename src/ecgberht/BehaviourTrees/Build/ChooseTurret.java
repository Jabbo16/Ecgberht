package ecgberht.BehaviourTrees.Build;
import ecgberht.brain.*;

import ecgberht.GameState;
import ecgberht.IntelligenceAgency;
import ecgberht.Util.MutablePair;
import ecgberht.brain.BrainAction;
import ecgberht.brain.BrainStatus;
import bwapi.Race;
import bwapi.TilePosition;
import bwapi.Unit;
import bwapi.UnitType;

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
            // Ground-cloak threats (Lurker/DT) without confirmed air need 1 choke/base detector per base,
            // avoiding spending 225+ minerals on 3 mineral/perimeter turrets before Academy & 2nd Barracks.
            return bases;
        }
        return reachedArmyForTurret ? 1 : 0;
    }

    public static int computeRequiredTurrets(
            int numBases,
            boolean hasAirOrCloakThreat,
            boolean hasConfirmedAirThreat,
            boolean reachedArmyForTurret,
            boolean underGroundOnlyAttack,
            int availGas,
            boolean mobileAAUnlocked) {
        if (!hasAirOrCloakThreat && !hasConfirmedAirThreat && underGroundOnlyAttack) {
            return 0;
        }
        if (hasConfirmedAirThreat && !mobileAAUnlocked && availGas >= 250) {
            return Math.min(4, Math.max(2, Math.max(1, numBases) * 2));
        }
        return computeRequiredTurrets(numBases, hasAirOrCloakThreat, hasConfirmedAirThreat, reachedArmyForTurret);
    }

    /**
     * Once our proactive Engineering Bay completes in non-proxy TvP (~05:15+) or TvZ (~04:30+),
     * guarantee at least 1 choke Missile Turret even if cloaked tech wasn't scouted yet
     * (prevents unscouted Fast Dark Templars or early Lurkers from wiping an expansion).
     */
    public static boolean needsProactiveChokeTurret(
            Race enemyRace,
            boolean isProxy,
            int frameCount,
            int existingOrPlannedTurrets) {
        return needsProactiveChokeTurret(enemyRace, isProxy, frameCount, existingOrPlannedTurrets, false, 2);
    }

    public static boolean needsProactiveChokeTurret(
            Race enemyRace,
            boolean isProxy,
            int frameCount,
            int existingOrPlannedTurrets,
            boolean protossFastExpandedNoCitadel,
            int dragoonsSeen) {
        if (isProxy) return false;
        if (enemyRace == Race.Protoss && !protossFastExpandedNoCitadel
                && (dragoonsSeen == 0 || existingOrPlannedTurrets == 1)) {
            // The second turret goes to the main, where a Shuttle can drop Dark Templar
            return existingOrPlannedTurrets < 2 && frameCount >= ChooseBay.blindDarkTemplarFrame(dragoonsSeen);
        }
        if (existingOrPlannedTurrets > 0) return false;
        if (enemyRace == Race.Protoss) {
            return frameCount >= (protossFastExpandedNoCitadel ? 24 * 390 : 24 * 315);
        }
        if (enemyRace == Race.Zerg) {
            return frameCount >= 24 * 270;
        }
        return false;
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

            int existingOrPlannedTurrets = gameState.tech.Ts.size();
            for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                if (w.first == UnitType.Terran_Missile_Turret) existingOrPlannedTurrets++;
            }
            for (Unit w : gameState.eco.workerTask.values()) {
                if (w.getType() == UnitType.Terran_Missile_Turret) existingOrPlannedTurrets++;
            }
            for (Unit w : gameState.tech.buildingLot) {
                if (w.getType() == UnitType.Terran_Missile_Turret) existingOrPlannedTurrets++;
            }
            boolean protossExpandedFirst = !IntelligenceAgency.enemyHasType(
                    UnitType.Protoss_Citadel_of_Adun, UnitType.Protoss_Templar_Archives)
                    && gameState.protossExpandedFirst();
            boolean underAttack = gameState.macro.buildContext(gameState).underAttack;
            boolean enemyHasGasOrTech = hasThreat
                    || IntelligenceAgency.enemyHasType(
                            UnitType.Protoss_Assimilator, UnitType.Protoss_Cybernetics_Core,
                            UnitType.Protoss_Citadel_of_Adun, UnitType.Protoss_Robotics_Facility,
                            UnitType.Zerg_Extractor, UnitType.Zerg_Lair, UnitType.Zerg_Hydralisk_Den,
                            UnitType.Terran_Refinery, UnitType.Terran_Factory, UnitType.Terran_Academy);
            boolean pureGroundUnderAttack = underAttack && !enemyHasGasOrTech;
            boolean proactiveChoke = !pureGroundUnderAttack && needsProactiveChokeTurret(
                    gameState.enemyRace, gameState.getStrat().proxy, gameState.frameCount, existingOrPlannedTurrets,
                    protossExpandedFirst, IntelligenceAgency.countKnownEnemies(UnitType.Protoss_Dragoon));

            if (urgentOnly && !hasThreat && !proactiveChoke) {
                return BrainStatus.FAILURE;
            }
            // For ground-cloak-only or proactive choke turrets (no Spire/Mutas yet), only 1 urgent choke turret
            // should preempt Refinery/Academy/Barracks/Factory; extra turrets wait for macro tier.
            if (urgentOnly && !hasConfirmedAir && !proactiveChoke && existingOrPlannedTurrets >= 1) {
                return BrainStatus.FAILURE;
            }
            int establishedBases = 0;
            for (ecgberht.BaseManager.Garrison b : gameState.baseManager.getMyBases()) {
                if (b != null && b.depot != null && b.depot.exists()
                        && (b.depot.isCompleted() || b.depot.getRemainingBuildTime() <= 24 * 18)) {
                    establishedBases++;
                }
            }
            boolean underGroundOnlyAttack = underAttack && !hasThreat && !proactiveChoke;
            boolean mobileAAUnlocked = !gameState.tech.Ps.isEmpty()
                    || gameState.tech.UBs.stream().anyMatch(u -> u.getType() == UnitType.Terran_Armory);
            int requiredTurrets = computeRequiredTurrets(
                    Math.max(1, establishedBases),
                    hasThreat,
                    hasConfirmedAir,
                    proactiveChoke || gameState.getArmySize() >= gameState.getStrat().armyForTurret,
                    underGroundOnlyAttack,
                    gameState.macro.getAvailableGas(gameState),
                    mobileAAUnlocked);
            if (proactiveChoke) requiredTurrets = Math.max(requiredTurrets, existingOrPlannedTurrets + 1);

            if (requiredTurrets == 0) {
                return BrainStatus.FAILURE;
            }

            boolean tech = false;
            for (Unit ub : gameState.tech.UBs) {
                if (ub.getType() == UnitType.Terran_Engineering_Bay) {
                    tech = true;
                    break;
                }
            }

            if (tech && gameState.tech.Ts.size() < requiredTurrets) {
                int building = 0;
                for (MutablePair<UnitType, TilePosition> w : gameState.eco.workerBuild.values()) {
                    if (w.first == UnitType.Terran_Missile_Turret) building++;
                }
                for (Unit w : gameState.eco.workerTask.values()) {
                    if (w.getType() == UnitType.Terran_Missile_Turret) building++;
                }
                for (Unit w : gameState.tech.buildingLot) {
                    if (w.getType() == UnitType.Terran_Missile_Turret) building++;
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
