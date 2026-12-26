package ecgberht;

import ecgberht.Agents.VesselAgent;
import ecgberht.BehaviourTrees.Build.ChooseExpand;
import ecgberht.BehaviourTrees.Training.ChooseGoliath;
import ecgberht.BehaviourTrees.Training.ChooseWraith;
import ecgberht.Util.RangedMicro;
import ecgberht.Util.Util;
import org.junit.jupiter.api.Test;
import bwapi.UnitType;
import bwapi.UpgradeType;

import static org.junit.jupiter.api.Assertions.*;

public class BehaviorUpgradesTest {

    @Test
    void chooseGoliath_protectsMachineShopFactoriesForTanksUnlessAirThreat() {
        // Without air threat and without addon-free Factory, low tank count & tight gas -> save Machine Shop for Tanks!
        assertEquals(7, IntelligenceAgency.computeDesiredTerranGoliaths(1, 1));
        assertEquals(0, IntelligenceAgency.computeDesiredTerranGoliaths(0, 0));
        assertFalse(ChooseGoliath.shouldTrainGoliath(0, 10, 3, false, false, 150));
        // With an addon-free Factory -> Goliath is allowed cleanly
        assertTrue(ChooseGoliath.shouldTrainGoliath(0, 10, 3, true, false, 150));
        // Against air threat (Carriers, Mutas, Wraiths) -> Goliath allowed immediately even on Machine Shop Factory
        assertTrue(ChooseGoliath.shouldTrainGoliath(0, 10, 2, false, true, 100));
        // Respects maxGoliaths cap
        assertFalse(ChooseGoliath.shouldTrainGoliath(10, 10, 10, true, true, 500));
    }

    @Test
    void chooseWraith_cutsProductionAgainstMassAAAndObserversExceptIslands() {
        // Mass Dragoons + Observer -> cap Wraiths at 2
        assertEquals(2, ChooseWraith.computeEffectiveMaxWraiths(10, "FullMech", false, true, 8, 0));
        // Mass Goliaths / Corsairs / Valkyries -> cap Wraiths at 2
        assertEquals(2, ChooseWraith.computeEffectiveMaxWraiths(10, "FullMech", false, false, 0, 5));
        // No observer + few Dragoons -> keep full cap
        assertEquals(10, ChooseWraith.computeEffectiveMaxWraiths(10, "FullMech", false, false, 6, 0));
        // Island map or PlasmaWraithHell -> keep full Wraith cap
        assertEquals(10, ChooseWraith.computeEffectiveMaxWraiths(10, "FullMech", true, true, 12, 6));
        assertEquals(10, ChooseWraith.computeEffectiveMaxWraiths(10, "PlasmaWraithHell", false, true, 12, 6));
    }

    @Test
    void vesselAgent_doesNotIrradiateWorkersOrMachines() {
        assertTrue(VesselAgent.isIrradiable(UnitType.Zerg_Lurker));
        assertTrue(VesselAgent.isIrradiable(UnitType.Terran_Marine));
        assertFalse(VesselAgent.isIrradiable(UnitType.Terran_SCV));
        assertFalse(VesselAgent.isIrradiable(UnitType.Terran_Vulture));
    }

    @Test
    void util_onlyUnitsThatCanMoveScoreForStandingStill() {
        assertTrue(Util.isMobile(UnitType.Terran_Siege_Tank_Siege_Mode));
        assertTrue(Util.isMobile(UnitType.Zerg_Lurker));
        assertFalse(Util.isMobile(UnitType.Zerg_Lurker_Egg));
        assertFalse(Util.isMobile(UnitType.Terran_Vulture_Spider_Mine));
        assertFalse(Util.isMobile(UnitType.Terran_Bunker));
    }

    @Test
    void vesselAgent_prioritizesDefilersEmpEnergyAndEngagedDefensiveMatrix() {
        double defilerScore = VesselAgent.scoreIrradiateTarget(UnitType.Zerg_Defiler, false, 1.0, 0);
        double lurkerScore = VesselAgent.scoreIrradiateTarget(UnitType.Zerg_Lurker, true, 1.0, 0);
        double ultraScore = VesselAgent.scoreIrradiateTarget(UnitType.Zerg_Ultralisk, false, 1.0, 0);
        double lingScore = VesselAgent.scoreIrradiateTarget(UnitType.Zerg_Zergling, false, 1.0, 0);
        assertTrue(defilerScore > lurkerScore, "Defilers must be top Irradiate priority");
        assertTrue(ultraScore > lingScore, "Ultralisks must outrank Zerglings for Irradiate");

        // High Templar with 100 energy and low shields MUST still beat a full-shield Dragoon for EMP!
        double htScore = VesselAgent.scoreEmpTarget(UnitType.Protoss_High_Templar, 100, 5, 0.1, 0.0);
        double dragoonScore = VesselAgent.scoreEmpTarget(UnitType.Protoss_Dragoon, 0, 80, 1.0, 0.0);
        assertTrue(htScore > dragoonScore && htScore >= 12.0, "High-energy HT must be EMP'd even at low shields");

        // Defensive Matrix works on engaged/damaged Siege Tanks even when isUnderAttack flickers false
        double engagedTankDm = VesselAgent.scoreDefensiveMatrixTarget(
                UnitType.Terran_Siege_Tank_Siege_Mode, 120, 150, false, true);
        double safeFullHpTankDm = VesselAgent.scoreDefensiveMatrixTarget(
                UnitType.Terran_Siege_Tank_Siege_Mode, 150, 150, false, false);
        assertTrue(engagedTankDm >= 8.0);
        assertEquals(0.0, safeFullHpTankDm, 1e-9);
    }

    @Test
    void defensiveMatrixWaitsForSiegedTanksInDanger() {
        double dyingGoliath = VesselAgent.scoreDefensiveMatrixTarget(UnitType.Terran_Goliath, 5, 125, true, true);
        double healthyTank = VesselAgent.scoreDefensiveMatrixTarget(
                UnitType.Terran_Siege_Tank_Siege_Mode, 150, 150, false, true);
        assertTrue(healthyTank > dyingGoliath);
        assertTrue(VesselAgent.hasEnergyForMatrix(100, true, true));
        assertFalse(VesselAgent.hasEnergyForMatrix(199, false, true));
        assertTrue(VesselAgent.hasEnergyForMatrix(200, false, true));
        assertTrue(VesselAgent.hasEnergyForMatrix(100, false, false));
    }

    @Test
    void stormEscapeAndDarkSwarmIneffectivenessWorkCorrectly() {
        int[] esc = RangedMicro.computeStormEscapePosition(520, 500, 500, 500, 128);
        assertEquals(628, esc[0]);
        assertEquals(500, esc[1]);

        // Direct-fire ground units are ineffective against ground targets under Dark Swarm
        assertTrue(Util.isIneffectiveUnderDarkSwarm(UnitType.Terran_Marine, false, true));
        assertTrue(Util.isIneffectiveUnderDarkSwarm(UnitType.Terran_Goliath, false, true));
        assertTrue(Util.isIneffectiveUnderDarkSwarm(UnitType.Terran_Vulture, false, true));
        // Firebats, Sieged Tank splash, and air targets remain effective!
        assertFalse(Util.isIneffectiveUnderDarkSwarm(UnitType.Terran_Firebat, false, true));
        assertFalse(Util.isIneffectiveUnderDarkSwarm(UnitType.Terran_Siege_Tank_Siege_Mode, false, true));
        assertFalse(Util.isIneffectiveUnderDarkSwarm(UnitType.Terran_Marine, true, true));
    }

    @Test
    void chooseExpand_earlyNaturalRequiresAllSafetyChecksClear() {
        // Safe FullMech with 1 Factory, Bunker/Tank, 420 minerals -> allowed!
        assertTrue(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullMech", 1, 4, 420, 1, 1, false, false, false, false, true));
        // Safe FullBio with 2 Barracks, 6 army, 420 minerals -> allowed!
        assertTrue(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullBio", 1, 6, 420, 0, 2, false, false, false, false, false));

        // Any danger flag MUST block early expansion!
        assertFalse(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullMech", 1, 6, 500, 1, 1, true, false, false, false, true)); // underDefense
        assertFalse(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullMech", 1, 6, 500, 1, 1, false, true, false, false, true)); // enemyIsRushing
        assertFalse(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullMech", 1, 6, 500, 1, 1, false, false, true, false, true)); // enemyNearNatural
        assertFalse(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullMech", 1, 6, 500, 1, 1, false, false, false, true, true)); // simLosing
        // Not enough minerals or already on 2 CCs -> false
        assertFalse(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullMech", 1, 6, 350, 1, 1, false, false, false, false, true));
        assertFalse(ChooseExpand.isSafeToTakeEarlyNatural(
                "FullMech", 2, 6, 500, 1, 1, false, false, false, false, true));
    }

    @Test
    void bioMechGoliathsAndSiegeModeUnderAttackGuardsWork() {
        // BioMech* strategies unlock Goliaths + Charon Boosters against air threats (e.g. Carriers),
        // while staying tank-focused when no air threat is present
        assertTrue(new ecgberht.Strategies.BioMech().trainUnits.contains(UnitType.Terran_Goliath));
        assertTrue(new ecgberht.Strategies.BioMechFE().trainUnits.contains(UnitType.Terran_Goliath));
        assertTrue(new ecgberht.Strategies.BioMechGreedyFE().trainUnits.contains(UnitType.Terran_Goliath));
        assertTrue(new ecgberht.Strategies.BioMechGreedyFE().upgradesToResearch.contains(
                UpgradeType.Charon_Boosters));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(0, 8, 4, true, false, 300, true));
        assertTrue(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(0, 8, 4, false, true, 100, true));

        // Do not spend 150m/150g on Siege Mode with 0 Tanks & <2 Factory units while under attack/rush
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldDelaySiegeModeForFirstUnits(true, 0, 0, 200, 150));
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldDelaySiegeModeForFirstUnits(true, 0, 1, 200, 150));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldDelaySiegeModeForFirstUnits(false, 0, 0, 200, 150));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldDelaySiegeModeForFirstUnits(true, 1, 1, 200, 150));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldDelaySiegeModeForFirstUnits(true, 0, 2, 200, 150));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldDelaySiegeModeForFirstUnits(true, 0, 0, 350, 300));
    }
}
