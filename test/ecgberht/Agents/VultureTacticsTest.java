package ecgberht.Agents;

import ecgberht.Agents.VultureTactics.VultureAction;
import ecgberht.Agents.VultureTactics.VultureDecisionContext;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.UnitType;

import static org.junit.jupiter.api.Assertions.*;

public class VultureTacticsTest {

    @Test
    void rangedThreatBuffer_detectsDragoonsAndCannonsBeforeEnteringTheirRange() {
        // Dragoon range 192: at 240px (outside range, inside +96 buffer) -> ALREADY flagged as ranged danger!
        assertTrue(VultureTactics.isRangedThreatInDangerRange(192, false, 240));
        assertFalse(VultureTactics.isRangedThreatInDangerRange(192, false, 350));

        // Bunker counts as ranged threat even if groundRange == 0
        assertTrue(VultureTactics.isRangedThreatInDangerRange(0, true, 240));

        // Zealot (range 15) is strictly melee -> not a ranged threat
        assertFalse(VultureTactics.isRangedThreatInDangerRange(15, false, 50));
    }

    @Test
    void concussiveTargetScoring_prioritizesWorkersAndRejectsDragoonsAndCannonCoveredTargets() {
        double openProbe = VultureTactics.scoreVultureTarget(UnitType.Protoss_Probe, 20, 20, 140, 0.0, 0.0);
        double cannonProbe = VultureTactics.scoreVultureTarget(UnitType.Protoss_Probe, 20, 20, 140, 24.0, 24.0);
        double dragoon = VultureTactics.scoreVultureTarget(UnitType.Protoss_Dragoon, 100, 100, 140, 0.0, 14.0);
        double cannon = VultureTactics.scoreVultureTarget(UnitType.Protoss_Photon_Cannon, 100, 100, 140, 26.0, 26.0);

        assertTrue(openProbe > 30.0);
        assertTrue(cannonProbe < 0.0, "Must not chase worker into a Photon Cannon");
        assertTrue(dragoon < 0.0, "Vulture deals 25% Concussive damage vs Dragoon and should not trade head-on");
        assertTrue(cannon < 0.0);
    }

    @Test
    void adaptiveGroupRunBy_soloVultureCautiousWhileSpeedPackCanRunPastMinorThreat() {
        // Path with 1 Dragoon (totalThreat=35, peakStatic=0):
        // Solo Vulture rejects it; 3+ Speed Vultures accept the run-by!
        assertFalse(VultureTactics.isRaidPathViable(true, 35.0, 0.0, 1, false));
        assertFalse(VultureTactics.isRaidPathViable(true, 35.0, 0.0, 1, true));
        assertTrue(VultureTactics.isRaidPathViable(true, 35.0, 0.0, 3, true));

        // Heavy Cannon/Bunker wall (peakStatic=36): even 4 Speed Vultures refuse to suicide!
        assertFalse(VultureTactics.isRaidPathViable(true, 40.0, 36.0, 4, true));
    }

    @Test
    void damagedVulture_retreatsForRepairInsteadOfSuiciding() {
        VultureDecisionContext ctx = new VultureDecisionContext();
        ctx.hp = 28; // <= 30
        ctx.hasEnemiesNearby = true;
        ctx.hasGoodTarget = true;
        assertEquals(VultureAction.RETREAT_REPAIR, VultureTactics.decideAction(ctx));

        ctx.retreatingForRepair = true;
        ctx.hasEnemiesNearby = false;
        ctx.hp = 45; // < 55 resume threshold
        assertEquals(VultureAction.RETREAT_REPAIR, VultureTactics.decideAction(ctx));

        ctx.hp = 60; // repaired -> back to raiding
        ctx.hasViableRaidPath = true;
        assertEquals(VultureAction.RAID_SAFE_PATH, VultureTactics.decideAction(ctx));
    }

    @Test
    void walledEnemyBase_switchesToMapControlAndMineLayingInsteadOfSuiciding() {
        VultureDecisionContext ctx = new VultureDecisionContext();
        ctx.hp = 80;
        ctx.hasEnemiesNearby = false;
        ctx.hasViableRaidPath = false; // all bases blocked by static defenses
        assertEquals(VultureAction.MAP_CONTROL_SCOUT, VultureTactics.decideAction(ctx));
    }

    @Test
    void combatDecisions_evadesStaticDefenseAndKitesMeleesCleanly() {
        // Encountering static defense -> EVADE_THREAT
        VultureDecisionContext ctx = new VultureDecisionContext();
        ctx.hp = 80;
        ctx.hasEnemiesNearby = true;
        ctx.hasStaticDefenseThreat = true;
        ctx.currentTileStaticThreat = 20.0;
        assertEquals(VultureAction.EVADE_THREAT, VultureTactics.decideAction(ctx));

        // Kiteable Zealots with weapon ready and safe distance -> ATTACK_TARGET
        ctx.hasStaticDefenseThreat = false;
        ctx.currentTileStaticThreat = 0.0;
        ctx.onlyKiteableMelees = true;
        ctx.hasGoodTarget = true;
        ctx.weaponCooldown = 0;
        ctx.closestThreatDist = 140.0;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(ctx));

        // On cooldown with patrol shot timing ready -> PATROL_SHOT
        ctx.weaponCooldown = 10;
        ctx.canPatrolShot = true;
        assertEquals(VultureAction.PATROL_SHOT, VultureTactics.decideAction(ctx));

        // Too close on cooldown -> KITE_SAFE
        ctx.canPatrolShot = false;
        assertEquals(VultureAction.KITE_SAFE, VultureTactics.decideAction(ctx));
    }

    @Test
    void droppedVultures_laserFocusMineralLineWorkersEvenUnderDefenderPressure() {
        // In drop-raid mode, workers overwhelmingly outscore Marines/Zealots and even stay positive near static defense
        double openProbe = VultureTactics.scoreVultureTarget(UnitType.Protoss_Probe, 20, 20, 140, 0.0, 0.0, true);
        double cannonProbe = VultureTactics.scoreVultureTarget(UnitType.Protoss_Probe, 20, 20, 140, 20.0, 20.0, true);
        double zealot = VultureTactics.scoreVultureTarget(UnitType.Protoss_Zealot, 100, 100, 100, 0.0, 8.0, true);
        assertTrue(openProbe > cannonProbe, "Still prefer uncovered worker over cannon-covered worker");
        assertTrue(cannonProbe > zealot, "Dropped Vultures must prioritize mineral-line workers over Zealots/defenders");
        assertTrue(cannonProbe > 40.0);

        // Even at low HP or losing sim against responding Dragoons, keep killing workers instead of driving home
        VultureDecisionContext dropCtx = new VultureDecisionContext();
        dropCtx.inDropRaidMode = true;
        dropCtx.hasWorkerTarget = true;
        dropCtx.hasGoodTarget = true;
        dropCtx.hasEnemiesNearby = true;
        dropCtx.simLose = true;
        dropCtx.hp = 24;
        dropCtx.weaponCooldown = 0;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(dropCtx));

        dropCtx.weaponCooldown = 12;
        assertEquals(VultureAction.KITE_SAFE, VultureTactics.decideAction(dropCtx));
    }

    @Test
    void vulture_neverKitesFleeingOrHarmlessTargets() {
        // Target cannot attack Vulture (e.g. High Templar / Medic / fleeing worker with no active threats) -> CHASE_TARGET!
        VultureDecisionContext ctx = new VultureDecisionContext();
        ctx.hp = 80;
        ctx.hasEnemiesNearby = true;
        ctx.hasActiveThreatNearby = false;
        ctx.hasGoodTarget = true;
        ctx.targetCanAttackMe = false;
        ctx.weaponCooldown = 18;
        ctx.closestThreatDist = Double.MAX_VALUE;
        assertEquals(VultureAction.CHASE_TARGET, VultureTactics.decideAction(ctx),
                "Vulture must chase harmless targets on cooldown instead of kiting away");

        // Fleeing worker during drop raid -> CHASE_TARGET instead of running away
        VultureDecisionContext dropChase = new VultureDecisionContext();
        dropChase.inDropRaidMode = true;
        dropChase.hasWorkerTarget = true;
        dropChase.hasGoodTarget = true;
        dropChase.hasEnemiesNearby = true;
        dropChase.hasActiveThreatNearby = false;
        dropChase.targetMovingAway = true;
        dropChase.weaponCooldown = 15;
        assertEquals(VultureAction.CHASE_TARGET, VultureTactics.decideAction(dropChase));
    }

    @Test
    void stuckDetection_flagsWedgedMovingVultureOnlyAfterThreshold() {
        assertFalse(VultureTactics.isStuck(500, 500, 505, 505, 20, true), "Under 30 frames is not stuck yet");
        assertFalse(VultureTactics.isStuck(500, 500, 505, 505, 45, false), "Not attempting to move is not stuck");
        assertFalse(VultureTactics.isStuck(540, 500, 500, 500, 45, true), "Moved >=24px is making progress");
        assertTrue(VultureTactics.isStuck(510, 505, 500, 500, 35, true), "Moved <24px over >=30 frames while moving is stuck");
    }

    @Test
    void scoutCadenceRaidPackGroupingAndActiveSpiderMines_workTogether() {
        // Expansion scout cadence: immediately visit unmined expansion when carrying a mine; otherwise wait 75s (120s if mined)
        assertTrue(VultureTactics.isExpansionStaleForScout(100, false, true));
        assertFalse(VultureTactics.isExpansionStaleForScout(24 * 30, false, false));
        assertTrue(VultureTactics.isExpansionStaleForScout(24 * 75, false, false));
        assertFalse(VultureTactics.isExpansionStaleForScout(24 * 90, true, true),
                "Already-mined expansion should not be re-scouted before 120s");
        assertTrue(VultureTactics.isExpansionStaleForScout(24 * 120, true, true));

        // Pack grouping: when 3+ total Vultures exist and pack has <3 nearby far from target -> RALLY_RAID_PACK
        assertTrue(VultureTactics.shouldRallyBeforeRaid(4, 1, true, 1200.0));
        assertFalse(VultureTactics.shouldRallyBeforeRaid(4, 3, true, 1200.0), "Pack of 3+ raids immediately");
        assertFalse(VultureTactics.shouldRallyBeforeRaid(4, 1, true, 300.0), "Already near target raids immediately");

        VultureDecisionContext packCtx = new VultureDecisionContext();
        packCtx.totalActiveVultures = 5;
        packCtx.nearbyAlliedVultures = 1;
        packCtx.shouldGroupForRaid = true;
        packCtx.hasViableRaidPath = true;
        assertEquals(VultureAction.RALLY_RAID_PACK, VultureTactics.decideAction(packCtx));

        // Non-scout with unused mines when bases are walled -> LAY_MAP_MINE instead of wandering as scout
        VultureDecisionContext mineCtx = new VultureDecisionContext();
        mineCtx.totalActiveVultures = 5;
        mineCtx.hasViableRaidPath = false;
        mineCtx.hasProactiveMineTarget = true;
        assertEquals(VultureAction.LAY_MAP_MINE, VultureTactics.decideAction(mineCtx));

        // Combat Spider Mines trigger actively against pursuing Dragoon/Tank/Zealot even 1v1
        assertTrue(VultureTactics.isHighValueMineTarget(UnitType.Protoss_Dragoon));
        assertTrue(VultureTactics.isHighValueMineTarget(UnitType.Terran_Siege_Tank_Tank_Mode));
        assertTrue(VultureTactics.shouldLayCombatMine(3, true, false, 24 * 5, 1, true, false, false));
        assertFalse(VultureTactics.shouldLayCombatMine(3, true, true, 24 * 5, 2, true, true, false));
        assertFalse(VultureTactics.shouldLayCombatMine(0, true, false, 24 * 5, 2, true, true, false));
    }

    @Test
    void corneredOrStuckVulture_firesBackInsteadOfFreezingWhenUnableToFlee() {
        VultureDecisionContext cornered = new VultureDecisionContext();
        cornered.hp = 60;
        cornered.hasEnemiesNearby = true;
        cornered.simLose = true;
        cornered.onlyKiteableMelees = false;
        cornered.hasStaticDefenseThreat = true;
        cornered.hasGoodTarget = false; // e.g. pinned by Dragoons/Cannons
        cornered.corneredOrStuck = true;
        cornered.anyGroundTargetInRange = true;
        cornered.weaponCooldown = 0;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(cornered),
                "Cornered Vulture unable to flee must shoot back when weapon is ready");

        // On weapon cooldown, still try to evade/unstick
        cornered.weaponCooldown = 12;
        assertEquals(VultureAction.EVADE_THREAT, VultureTactics.decideAction(cornered));
    }

    @Test
    void activeMineOrderProtection_preservesPlaceMineAcrossLatencyAndCombatDrop() {
        // Protect across BWAPI command latency window before Order.PlaceMine registers
        assertTrue(VultureTactics.shouldKeepActiveMineOrder(false, 2, 16.0, 80, false, false));
        assertTrue(VultureTactics.shouldKeepActiveMineOrder(false, 8, 96.0, 60, false, true));
        assertFalse(VultureTactics.shouldKeepActiveMineOrder(false, 12, 16.0, 80, false, false));

        // Active Order.PlaceMine at our feet completes even under pursuit, unless 1-shot from death
        assertTrue(VultureTactics.shouldKeepActiveMineOrder(true, 18, 24.0, 55, true, true));
        assertFalse(VultureTactics.shouldKeepActiveMineOrder(true, 18, 24.0, 18, true, true));

        // Remote proactive mine aborts if under lethal fire or melee touching; times out after 3s
        assertFalse(VultureTactics.shouldKeepActiveMineOrder(true, 25, 110.0, 80, true, false));
        assertFalse(VultureTactics.shouldKeepActiveMineOrder(true, 25, 110.0, 80, false, true));
        assertFalse(VultureTactics.shouldKeepActiveMineOrder(true, 80, 30.0, 80, false, false));

        // In-stride combat mine drop shifts ~28px away from pursuer
        int[] drop = VultureTactics.computeCombatMineDropPos(200, 200, 100, 200);
        assertEquals(228, drop[0]);
        assertEquals(200, drop[1]);
    }
}
