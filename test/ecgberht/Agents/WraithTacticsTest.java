package ecgberht.Agents;

import ecgberht.Agents.WraithTactics.WraithAction;
import ecgberht.Agents.WraithTactics.WraithDecisionContext;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class WraithTacticsTest {

    @Test
    void baseSelection_prefersUndefendedExpansionOverTurretedMain() {
        double turretedMain = WraithTactics.scoreHarassBase(16, 22.0, 35.0, 1200, false, true);
        double openNatural = WraithTactics.scoreHarassBase(10, 0.0, 0.0, 1500, false, false);
        assertTrue(openNatural > turretedMain, "Wraith should raid undefended natural instead of flying into turrets");
    }

    @Test
    void targetScoring_prefersUncoveredWorkerOverTurretCoveredWorker() {
        double safeWorker = WraithTactics.scoreWraithTarget(UnitType.Protoss_Probe, 20, 20, 150, 160, 0.0, false, false);
        double coveredWorker = WraithTactics.scoreWraithTarget(UnitType.Protoss_Probe, 20, 20, 100, 160, 22.0, true, false);
        assertTrue(safeWorker > coveredWorker, "Wraith should prefer worker outside anti-air coverage");
        assertTrue(coveredWorker < 0.0, "Turret-covered worker should score negative when uncloaked");

        // Safely cloaked over Marines (no detector): still high positive score!
        double marineGuardedWorkerCloaked = WraithTactics.scoreWraithTarget(
                UnitType.Terran_SCV, 60, 60, 120, 160, 14.0, false, true);
        assertTrue(marineGuardedWorkerCloaked > 20.0);
    }

    @Test
    void cloakLogic_cloaksOverNonDetectorAAAndStaysUntilLowEnergyOrDetector() {
        WraithDecisionContext ctx = new WraithDecisionContext();
        ctx.frameCount = 2000;
        ctx.hp = 120;
        ctx.energy = 60;
        ctx.cloakResearched = true;
        ctx.hasNonDetectorAirThreatNearby = true;
        ctx.currentTileAirThreat = 12.0;
        ctx.hasValidTarget = true;
        ctx.targetInWeaponRange = true;
        ctx.targetIsHighValue = true;

        // Activates cloak with >= 45 energy against non-detector AA
        assertEquals(WraithAction.CLOAK, WraithTactics.decideAction(ctx));

        // While safely cloaked with > 15 energy -> stays and attacks workers!
        ctx.isCloaked = true;
        ctx.lastCloakFrame = 2000;
        ctx.frameCount = 2020;
        assertEquals(WraithAction.ATTACK_TARGET, WraithTactics.decideAction(ctx));

        // When energy drops to <= 15 while surrounded by AA -> disengages BEFORE decloaking!
        ctx.energy = 14;
        assertEquals(WraithAction.DODGE_AA, WraithTactics.decideAction(ctx));

        // If detector appears -> decloak immediately to save energy!
        ctx.energy = 50;
        ctx.inDetectorGrid = true;
        assertEquals(WraithAction.DECLOAK, WraithTactics.decideAction(ctx));
    }

    @Test
    void cloakLogic_doesNotWasteCloakAtLowEnergyAndRespectsHoldHysteresis() {
        WraithDecisionContext ctx = new WraithDecisionContext();
        ctx.cloakResearched = true;
        ctx.isDetected = true; // BWAPI always reports isDetected()==true for uncloaked units!
        ctx.inDetectorGrid = false;
        ctx.energy = 30; // < 35 minimum to activate
        ctx.currentTileAirThreat = 15.0;
        ctx.hasNonDetectorAirThreatNearby = true;
        ctx.weaponReady = false;
        assertEquals(WraithAction.DODGE_AA, WraithTactics.decideAction(ctx));

        // Enough energy even with BWAPI uncloaked isDetected=true -> MUST activate cloak!
        ctx.energy = 40;
        assertEquals(WraithAction.CLOAK, WraithTactics.decideAction(ctx),
                "Uncloaked Wraith must activate Cloak even when BWAPI reports isDetected=true");

        // Inside actual enemy detector coverage -> do NOT waste cloak
        ctx.inDetectorGrid = true;
        assertEquals(WraithAction.DODGE_AA, WraithTactics.decideAction(ctx));
        ctx.inDetectorGrid = false;

        // Hold hysteresis: don't immediately decloak 15 frames after cloaking
        ctx.isCloaked = true;
        ctx.isDetected = false;
        ctx.energy = 50;
        ctx.currentTileAirThreat = 0.0;
        ctx.hasNonDetectorAirThreatNearby = false;
        ctx.lastCloakFrame = 1000;
        ctx.frameCount = 1015; // < 48 hold frames
        assertNotEquals(WraithAction.DECLOAK, WraithTactics.decideAction(ctx));

        ctx.frameCount = 1060; // >= 48 hold frames and no threats -> decloak to conserve energy
        assertEquals(WraithAction.DECLOAK, WraithTactics.decideAction(ctx));
    }

    @Test
    void lowHpWraith_retreatsForRepairAndResumesOnceHealed() {
        WraithDecisionContext ctx = new WraithDecisionContext();
        ctx.hp = 35; // <= 42 threshold
        ctx.currentTileAirThreat = 10.0;
        assertEquals(WraithAction.RETREAT_REPAIR, WraithTactics.decideAction(ctx));

        // Stays retreating until repaired >= 84 HP
        ctx.retreatingForRepair = true;
        ctx.currentTileAirThreat = 0.0;
        ctx.hp = 70;
        assertEquals(WraithAction.RETREAT_REPAIR, WraithTactics.decideAction(ctx));

        // Once repaired >= 84 HP -> resumes raiding
        ctx.hp = 90;
        assertEquals(WraithAction.NAVIGATE_SAFE_PATH, WraithTactics.decideAction(ctx));
    }

    @Test
    void mineralLineFocus_ignoresEnRouteDistractionsAndPicksUncoveredFlank() {
        // En route to mineral line -> reject Pylon & Zealot, still snipe Probe/Overlord!
        double pylonEnRoute = WraithTactics.scoreWraithTarget(
                UnitType.Protoss_Pylon, 300, 300, 120, 160, 0.0, false, false, true);
        double zealotEnRoute = WraithTactics.scoreWraithTarget(
                UnitType.Protoss_Zealot, 100, 100, 120, 160, 0.0, false, false, true);
        double probeEnRoute = WraithTactics.scoreWraithTarget(
                UnitType.Protoss_Probe, 20, 20, 120, 160, 0.0, false, false, true);
        assertTrue(pylonEnRoute < -10.0);
        assertTrue(zealotEnRoute < -10.0);
        assertTrue(probeEnRoute > 30.0);

        // Multi-point mineral line selection picks the uncovered right flank over turreted center/left
        double[] threats = {22.0, 18.0, 0.0, 12.0};
        boolean[] detected = {true, true, false, false};
        double[] dists = {800.0, 820.0, 900.0, 850.0};
        assertEquals(2, WraithTactics.selectBestRaidPointIndex(threats, detected, dists, false));
    }

    @Test
    void wraith_doesNotDodgeWhenNearbyAAIsFleeing() {
        WraithDecisionContext ctx = new WraithDecisionContext();
        ctx.hp = 120;
        ctx.currentTileAirThreat = 8.0; // low threat from a single fleeing Marine/Hydra
        ctx.weaponReady = false;
        ctx.aaThreatActivelyEngaging = false;
        ctx.hasValidTarget = true;
        ctx.targetInWeaponRange = true;
        ctx.targetTileAirThreat = 8.0;
        assertEquals(WraithAction.ATTACK_TARGET, WraithTactics.decideAction(ctx),
                "Wraith should stay on target instead of kiting a fleeing AA unit");
    }

    @Test
    void overlordHunting_prioritizesIsolatedOverlordsAndChecksAirShotHeadingAlignment() {
        double safeOv = WraithTactics.scoreOverlordHuntTarget(600.0, 0.0, true, 2);
        double defendedOv = WraithTactics.scoreOverlordHuntTarget(600.0, 14.0, true, 2);
        assertTrue(safeOv > 120.0, "Isolated Overlord with Cloak + 2 Wraiths should score strongly");
        assertTrue(defendedOv < -1000.0, "Overlord covered by AA threat must be rejected");

        // With Cloak or 2+ Wraiths, Overlord outscores Drone (removes detector + full 20 air damage)
        double ovScore = WraithTactics.scoreWraithTarget(
                UnitType.Zerg_Overlord, 200, 200, 140, 160, 0.0, false, false, false, true, 2);
        double droneScore = WraithTactics.scoreWraithTarget(
                UnitType.Zerg_Drone, 40, 40, 140, 160, 0.0, false, false, false, true, 2);
        assertTrue(ovScore > droneScore, "Overlord should outscore Drone when Cloak or 2+ Wraiths are present");

        // Angle-gated air shot alignment (<= ~20 deg when dist > 48px)
        assertTrue(WraithTactics.isHeadingAlignedForAirShot(0.0, 120.0, 10.0, 120.4));
        assertFalse(WraithTactics.isHeadingAlignedForAirShot(0.0, -100.0, 0.0, 100.0));
        assertTrue(WraithTactics.isHeadingAlignedForAirShot(0.0, -30.0, 0.0, 30.0),
                "Very close targets (<=48px) always pass alignment check");
    }

    @Test
    void wraithSelfDefense_fightsBackHitAndRunWhenWinnableAndFleesWhenOutnumberedOrStaticAA() {
        // Scourge scores above Drones/Overlords so Wraiths snipe them before impact
        assertTrue(WraithTactics.getTargetBaseValue(UnitType.Zerg_Scourge, false, 1)
                > WraithTactics.getTargetBaseValue(UnitType.Zerg_Drone, false, 1));

        // Winnable air fight (e.g. 3 Wraiths vs 2 Mutalisks, no static AA): shoot when weaponReady, kite on cooldown!
        WraithDecisionContext fight = new WraithDecisionContext();
        fight.hp = 100;
        fight.currentTileAirThreat = 24.0;
        fight.aaThreatActivelyEngaging = true;
        fight.hasStaticAirDefenseNearby = false;
        fight.canWinLocalAirFight = true;
        fight.attackedByAirThreat = true;
        fight.hasValidTarget = true;
        fight.targetInWeaponRange = true;
        fight.weaponReady = true;
        assertEquals(WraithAction.ATTACK_TARGET, WraithTactics.decideAction(fight),
                "Wraith must shoot back in a winnable air/AA fight when weapon is ready");

        fight.weaponReady = false;
        assertEquals(WraithAction.DODGE_AA, WraithTactics.decideAction(fight),
                "Wraith must kite at cruise speed during weapon cooldown");

        // Static AA turret/spore nearby -> fleeing is better even when weaponReady!
        fight.weaponReady = true;
        fight.hasStaticAirDefenseNearby = true;
        assertEquals(WraithAction.DODGE_AA, WraithTactics.decideAction(fight),
                "Never trade uncloaked under static anti-air");

        // Losing fight against ground AA (not air threat) -> flee!
        fight.hasStaticAirDefenseNearby = false;
        fight.canWinLocalAirFight = false;
        fight.attackedByAirThreat = false;
        assertEquals(WraithAction.DODGE_AA, WraithTactics.decideAction(fight));
    }

    @Test
    void squadSupport_staysEngagedOnCooldownUnderModerateAAAndScoresCombatTargetsPositively() {
        WraithDecisionContext ctx = new WraithDecisionContext();
        ctx.hp = 100;
        ctx.supportingWinningSquad = true;
        ctx.hasValidTarget = true;
        ctx.targetInWeaponRange = true;
        ctx.weaponReady = false;
        ctx.currentTileAirThreat = 16.0;
        ctx.targetTileAirThreat = 16.0;
        ctx.aaThreatActivelyEngaging = true;
        assertEquals(WraithAction.ATTACK_TARGET, WraithTactics.decideAction(ctx),
                "Wraith supporting a winning squad should stay engaged on cooldown instead of dodging");

        double dragoonScore = WraithTactics.scoreWraithTarget(
                UnitType.Protoss_Dragoon, 100, 100, 150, 160,
                14.0, false, false, true, false, 1, true, true);
        double reaverScore = WraithTactics.scoreWraithTarget(
                UnitType.Protoss_Reaver, 100, 100, 180, 160,
                14.0, false, false, true, false, 1, true, true);
        double mutaScore = WraithTactics.scoreWraithTarget(
                UnitType.Zerg_Mutalisk, 120, 120, 150, 160,
                16.0, false, false, true, false, 1, true, true);
        assertTrue(dragoonScore > 0.0, "Dragoon must score positively during squad fight even en route");
        assertTrue(reaverScore > 0.0, "Reaver must score positively during squad fight even en route");
        assertTrue(mutaScore > 0.0, "Mutalisk must score positively during squad fight even en route");
    }

    @Test
    void packCommitment_commitsNearStaticAAForFourPlusWraithsWhileSoloDodges() {
        WraithDecisionContext pack = new WraithDecisionContext();
        pack.hp = 110;
        pack.nearbyAlliedWraiths = 4;
        pack.canWinMixedFight = true;
        pack.hasStaticAirDefenseNearby = true;
        pack.hasValidTarget = true;
        pack.targetInWeaponRange = true;
        pack.weaponReady = true;
        pack.currentTileAirThreat = 20.0;
        pack.targetTileAirThreat = 20.0;
        assertEquals(WraithAction.ATTACK_TARGET, WraithTactics.decideAction(pack),
                "Healthy pack of 4+ Wraiths in a winnable mixed fight commits even near static AA");

        WraithDecisionContext solo = new WraithDecisionContext();
        solo.hp = 110;
        solo.nearbyAlliedWraiths = 1;
        solo.canWinMixedFight = true;
        solo.hasStaticAirDefenseNearby = true;
        solo.hasValidTarget = true;
        solo.targetInWeaponRange = true;
        solo.weaponReady = true;
        solo.currentTileAirThreat = 20.0;
        solo.targetTileAirThreat = 20.0;
        assertEquals(WraithAction.DODGE_AA, WraithTactics.decideAction(solo),
                "Solo Wraith still dodges static AA even if canWinMixedFight is true");
    }

    @Test
    void navigationFallback_returnsSupportSquadWhenNoSafeRaidPathAndActiveSquadExists() {
        WraithDecisionContext ctx = new WraithDecisionContext();
        ctx.hp = 120;
        ctx.hasValidTarget = false;
        ctx.hasSafeRaidPath = false;
        ctx.hasActiveSquadToSupport = true;
        assertEquals(WraithAction.SUPPORT_SQUAD, WraithTactics.decideAction(ctx),
                "Wraith with no safe raid path and an active squad should fly to support the squad");

        ctx.hasSafeRaidPath = true;
        assertEquals(WraithAction.NAVIGATE_SAFE_PATH, WraithTactics.decideAction(ctx));
    }
}
