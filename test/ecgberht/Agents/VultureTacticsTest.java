package ecgberht.Agents;

import ecgberht.Agents.VultureTactics.VultureAction;
import ecgberht.Agents.VultureTactics.VultureDecisionContext;
import org.junit.jupiter.api.Test;
import bwapi.UnitType;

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
    void countsTheShotsBeforeItLeavesTheReach() {
        assertEquals(-1, VultureTactics.framesInReach(160, 200, 6.4, 5));
        assertEquals(10, VultureTactics.framesInReach(160, 96, 6.4, 0), 0.01);
        assertEquals(VultureTactics.MAX_FRAMES_IN_REACH, VultureTactics.framesInReach(160, 96, 6.4, 6.5), 0.01);
        assertEquals(0, VultureTactics.shotsWithin(-1, 0, 30));
        assertEquals(2, VultureTactics.shotsWithin(40, 5, 30));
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
    void scoutsWatchTheEnemyAndTheRestOnlyRaidsAsAPack() {
        VultureDecisionContext watcher = new VultureDecisionContext();
        watcher.isDesignatedScout = true;
        watcher.hasViableRaidPath = true;
        assertEquals(VultureAction.WATCH_POST, VultureTactics.decideAction(watcher));
        watcher.hasProactiveMineTarget = true;
        assertEquals(VultureAction.LAY_MAP_MINE, VultureTactics.decideAction(watcher));

        VultureDecisionContext second = new VultureDecisionContext();
        second.isSecondaryScout = true;
        assertEquals(VultureAction.MAP_CONTROL_SCOUT, VultureTactics.decideAction(second));

        VultureDecisionContext raider = new VultureDecisionContext();
        raider.hasViableRaidPath = true;
        raider.waitsForPack = true;
        assertEquals(VultureAction.RALLY_RAID_PACK, VultureTactics.decideAction(raider));
        raider.waitsForPack = false;
        assertEquals(VultureAction.RAID_SAFE_PATH, VultureTactics.decideAction(raider));

        java.util.List<int[]> path = new java.util.ArrayList<>();
        for (int x = 0; x < 40; x++) path.add(new int[]{x, 0});
        assertEquals(19, VultureTactics.watchTileIndex(path, t -> t[0] < 12));
        assertEquals(39, VultureTactics.watchTileIndex(path, t -> true));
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

        packCtx.hasProactiveMineTarget = true;
        assertEquals(VultureAction.LAY_MAP_MINE, VultureTactics.decideAction(packCtx),
                "Use the mines instead of waiting for the pack");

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

    @Test
    void patrolMicro30Deg_disablesNearOwnTanksAndMismatchedClosestEnemy() {
        // Ready to glide-shoot at 130px against kiteable melee when clear of own Tanks
        assertTrue(VultureTactics.canUsePatrolMicro(false, true, true, 130.0, 160.0, 0, 6.4));
        // Disabled within 8 tiles of own Tanks!
        assertFalse(VultureTactics.canUsePatrolMicro(true, true, true, 130.0, 160.0, 0, 6.4));
        // Disabled if closest enemy is a different unit type than target
        assertFalse(VultureTactics.canUsePatrolMicro(false, false, true, 130.0, 160.0, 0, 6.4));
        // Disabled against ranged threats
        assertFalse(VultureTactics.canUsePatrolMicro(false, true, false, 130.0, 160.0, 0, 6.4));

        // +30 deg patrol position while kiting east away from west enemy, moving northeast
        int[] pt = VultureTactics.computePatrolPosition30Deg(200, 200, 100, 200, 5.0, 2.0, 160.0);
        // Expected direction is (+cos30, +sin30) * 152 ~= (+132, +76) -> (332, 276)
        assertTrue(pt[0] > 320 && pt[0] < 345, "Patrol X should project ~+132px east, got " + pt[0]);
        assertTrue(pt[1] > 265 && pt[1] < 290, "Patrol Y should project ~+76px south-east, got " + pt[1]);

        // decideAction blocks PATROL_SHOT when nearOwnTank is true
        VultureDecisionContext ctx = new VultureDecisionContext();
        ctx.hp = 80;
        ctx.hasEnemiesNearby = true;
        ctx.hasActiveThreatNearby = true;
        ctx.onlyKiteableMelees = true;
        ctx.hasGoodTarget = true;
        ctx.weaponCooldown = 0;
        ctx.closestThreatDist = 130.0;
        ctx.canPatrolShot = true;
        ctx.nearOwnTank = false;
        assertEquals(VultureAction.PATROL_SHOT, VultureTactics.decideAction(ctx));

        ctx.nearOwnTank = true;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(ctx));
    }

    @Test
    void dragoonCloseMineGateAndSharedReservations_preventSoloSuicideAndDoubleMining() {
        VultureTactics.resetStaticState();

        // Solo Vulture inside Dragoon range (<= 224px) without Tank/Bunker support -> blocked!
        assertTrue(VultureTactics.isSoloDragoonMineBlocked(UnitType.Protoss_Dragoon, 190.0, 1, false));
        assertFalse(VultureTactics.shouldLayCombatMine(3, true, false, 24 * 5, 1, true, true, false, true));

        // With a 2nd Vulture, or Tank/Bunker support, or outside 224px -> allowed!
        assertFalse(VultureTactics.isSoloDragoonMineBlocked(UnitType.Protoss_Dragoon, 190.0, 2, false));
        assertFalse(VultureTactics.isSoloDragoonMineBlocked(UnitType.Protoss_Dragoon, 190.0, 1, true));
        assertFalse(VultureTactics.isSoloDragoonMineBlocked(UnitType.Protoss_Dragoon, 260.0, 1, false));
        assertFalse(VultureTactics.isSoloDragoonMineBlocked(UnitType.Protoss_Zealot, 120.0, 1, false));

        // Shared mine target reservation: Vulture 1 reserves enemy 77 at frame 1000
        VultureTactics.reserveMineTarget(77, 1, 1000);
        assertFalse(VultureTactics.isMineTargetReservedByOther(77, 1, 1020));
        assertTrue(VultureTactics.isMineTargetReservedByOther(77, 2, 1020));
        // Expires after MINE_TARGET_RESERVATION_FRAMES
        assertFalse(VultureTactics.isMineTargetReservedByOther(77, 2, 1000 + VultureTactics.MINE_TARGET_RESERVATION_FRAMES + 1));

        // Shared mine position reservation & release on cancel/death
        VultureTactics.reserveMinePosition(500, 500, 1, 2000);
        assertTrue(VultureTactics.isMinePositionReservedByOther(540, 520, 2, 2010, 160.0));
        assertFalse(VultureTactics.isMinePositionReservedByOther(800, 500, 2, 2010, 160.0));
        VultureTactics.releaseMineReservationsByVulture(1);
        assertFalse(VultureTactics.isMinePositionReservedByOther(540, 520, 2, 2010, 160.0));
    }

    @Test
    void friendlyMineSplashAvoidanceAndEnemyMineClearing_workSafely() {
        // Burrowed friendly mine is dormant -> not chasing
        assertFalse(VultureTactics.isFriendlyMineActivelyChasing(true, true, true, true, 50.0));
        // Unburrowed friendly mine with target or moving near enemy -> chasing!
        assertTrue(VultureTactics.isFriendlyMineActivelyChasing(true, false, true, false, 300.0));
        assertTrue(VultureTactics.isFriendlyMineActivelyChasing(true, false, false, true, 120.0));
        // Newly placed unburrowed mine with no enemy nearby -> not chasing
        assertFalse(VultureTactics.isFriendlyMineActivelyChasing(true, false, false, false, 400.0));

        // Mobile ground allies flee < 6 tiles (192px); flyers and sieged tanks do not
        assertTrue(VultureTactics.shouldFleeFriendlyMineSplash(false, false, 150.0));
        assertFalse(VultureTactics.shouldFleeFriendlyMineSplash(false, false, 210.0));
        assertFalse(VultureTactics.shouldFleeFriendlyMineSplash(true, false, 80.0));
        assertFalse(VultureTactics.shouldFleeFriendlyMineSplash(false, true, 80.0));

        // Detected burrowed enemy Spider Mine: clear safely from outside 3-tile trigger radius (>= 104px)
        assertTrue(VultureTactics.shouldClearEnemyMineNow(
                UnitType.Terran_Vulture_Spider_Mine, true, false, true, 160.0, 140.0));
        // Do NOT clear burrowed mine if already inside trigger radius or unit range is too short (Firebat 32px)
        assertFalse(VultureTactics.shouldClearEnemyMineNow(
                UnitType.Terran_Vulture_Spider_Mine, true, false, true, 160.0, 80.0));
        assertFalse(VultureTactics.shouldClearEnemyMineNow(
                UnitType.Terran_Vulture_Spider_Mine, true, false, true, 32.0, 110.0));
        // Undetected burrowed mine cannot be shot
        assertFalse(VultureTactics.shouldClearEnemyMineNow(
                UnitType.Terran_Vulture_Spider_Mine, true, true, true, 160.0, 140.0));
        // Unburrowed enemy mine charging us -> shoot immediately even < 104px!
        assertTrue(VultureTactics.shouldClearEnemyMineNow(
                UnitType.Terran_Vulture_Spider_Mine, true, false, false, 160.0, 70.0));
        // Vulture scores enemy Spider Mine highly (1-shot kill with Concussive damage!)
        assertTrue(VultureTactics.getConcussiveTargetValue(UnitType.Terran_Vulture_Spider_Mine) >= 20.0);
    }

    @Test
    void raidPackHysteresisAndOwnExpansionMineGuard_preventThirdBaseOscillation() {
        // While rallying, waits until 3 Vultures gather within tight radius (320px)
        assertTrue(VultureTactics.shouldRallyBeforeRaidWithHysteresis(4, 2, 3, true, 1200.0, true));
        assertFalse(VultureTactics.shouldRallyBeforeRaidWithHysteresis(4, 3, 3, true, 1200.0, true));

        // Once committed to raid (currentlyRallying=false), stays raiding even when tight count drops to 2
        // as long as >= 2 Vultures remain within wide radius (512px) — stops 320px boundary ping-pong!
        assertFalse(VultureTactics.shouldRallyBeforeRaidWithHysteresis(4, 2, 2, true, 1200.0, false));
        // Only falls back to rallying if isolated (wide count < 2)
        assertTrue(VultureTactics.shouldRallyBeforeRaidWithHysteresis(4, 1, 1, true, 1200.0, false));

        // Never plant Spider Mines on our own close/third expansion on our side of the map
        assertTrue(VultureTactics.shouldSkipMiningOwnExpansion(900, 3200),
                "Natural/3rd expansion near our main must not be mined by own Vultures");
        assertTrue(VultureTactics.shouldSkipMiningOwnExpansion(1600, 3000),
                "Expansion clearly on our half of the map (< 72% enemy dist) must not be mined");
        assertFalse(VultureTactics.shouldSkipMiningOwnExpansion(2800, 1400),
                "Enemy-side expansion should be mined to block enemy expanding");
        assertFalse(VultureTactics.shouldSkipMiningOwnExpansion(2200, 2200),
                "Contested mid-map expansion should be mined");
    }

    @Test
    void midMapAntiStuckHelpers_filterFarSimEnemiesTimeOutRepairAndCheckMobileThreat() {
        assertTrue(VultureTactics.isSimEnemyRelevantForVulture(true, 350.0));
        assertFalse(VultureTactics.isSimEnemyRelevantForVulture(true, 700.0));
        assertFalse(VultureTactics.isSimEnemyRelevantForVulture(false, 100.0));

        assertFalse(VultureTactics.isRetreatRepairEnRouteTimedOut(100, 100 + 24 * 10));
        assertTrue(VultureTactics.isRetreatRepairEnRouteTimedOut(100, 100 + 24 * 20));
        assertFalse(VultureTactics.isRetreatRepairEnRouteTimedOut(-1, 5000));

        assertTrue(VultureTactics.isRallyPointSafe(0.0, 0.0));
        assertFalse(VultureTactics.isRallyPointSafe(10.0, 0.0));
        assertFalse(VultureTactics.isRallyPointSafe(0.0, 12.0));
    }

    @Test
    void winningPacksAndSquadSupport_engageStaticDefensesInsteadOfEvading() {
        // Pure helper gates
        assertTrue(VultureTactics.canEngageStaticDefense(false, 5, false));
        assertFalse(VultureTactics.canEngageStaticDefense(false, 4, false));
        assertTrue(VultureTactics.canEngageStaticDefense(false, 2, true));
        assertFalse(VultureTactics.canEngageStaticDefense(false, 1, true));
        assertFalse(VultureTactics.canEngageStaticDefense(true, 6, true));

        // 5+ Vultures with !simLose score Cannons/Sunkens/Bunkers positively
        assertTrue(VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Photon_Cannon, 100, 100, 140, 26.0, 26.0, false, false, 5, false) > 0.0);
        assertTrue(VultureTactics.scoreVultureTarget(
                UnitType.Zerg_Sunken_Colony, 300, 300, 140, 26.0, 26.0, false, false, 5, false) > 0.0);
        assertTrue(VultureTactics.scoreVultureTarget(
                UnitType.Terran_Bunker, 350, 350, 140, 26.0, 26.0, false, false, 5, false) > 0.0);

        // 2+ Vultures with squad support and !simLose also score static defenses positively
        assertTrue(VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Photon_Cannon, 100, 100, 140, 26.0, 26.0, false, false, 2, true) > 0.0);

        // Solo Vulture still rejects Cannons/Sunkens/Bunkers
        assertTrue(VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Photon_Cannon, 100, 100, 140, 26.0, 26.0, false, false, 1, false) < 0.0);

        // decideAction: 5+ Vultures or 2+ with squad support attack static defense instead of evading
        VultureDecisionContext packCtx = new VultureDecisionContext();
        packCtx.hp = 80;
        packCtx.hasEnemiesNearby = true;
        packCtx.hasStaticDefenseThreat = true;
        packCtx.currentTileStaticThreat = 20.0;
        packCtx.onlyKiteableMelees = false;
        packCtx.simLose = false;
        packCtx.nearbyAlliedVultures = 5;
        packCtx.canOverwhelmStaticDefense = true;
        packCtx.hasGoodTarget = true;
        packCtx.weaponCooldown = 0;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(packCtx));

        // 2 Vultures + squad support also attacks instead of evading
        packCtx.nearbyAlliedVultures = 2;
        packCtx.hasFriendlyArmySupport = true;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(packCtx));

        // Solo Vulture without support/pack still evades static defense
        VultureDecisionContext soloCtx = new VultureDecisionContext();
        soloCtx.hp = 80;
        soloCtx.hasEnemiesNearby = true;
        soloCtx.hasStaticDefenseThreat = true;
        soloCtx.currentTileStaticThreat = 20.0;
        soloCtx.onlyKiteableMelees = false;
        soloCtx.canOverwhelmStaticDefense = false;
        soloCtx.hasGoodTarget = false;
        assertEquals(VultureAction.EVADE_THREAT, VultureTactics.decideAction(soloCtx));
    }

    @Test
    void vulturePackOrSquadSupport_scoresReaverHighAndEngages() {
        assertTrue(VultureTactics.canEngageHeavyOrReaver(UnitType.Protoss_Reaver, false, 3, false));
        assertTrue(VultureTactics.canEngageHeavyOrReaver(UnitType.Protoss_Reaver, false, 1, true));
        assertFalse(VultureTactics.canEngageHeavyOrReaver(UnitType.Protoss_Reaver, false, 2, false));
        assertFalse(VultureTactics.canEngageHeavyOrReaver(UnitType.Protoss_Reaver, true, 4, true));

        double packReaverScore = VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Reaver, 100, 100, 140, 0.0, 24.0, false, false, 3, false);
        double supportReaverScore = VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Reaver, 100, 100, 140, 0.0, 24.0, false, false, 1, true);
        double soloReaverScore = VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Reaver, 100, 100, 140, 0.0, 24.0, false, false, 1, false);

        assertTrue(packReaverScore > 20.0, "3+ winning Vultures must score Reaver > 20, got " + packReaverScore);
        assertTrue(supportReaverScore > 20.0, "Squad-supported Vulture must score Reaver > 20, got " + supportReaverScore);
        assertTrue(soloReaverScore < 0.0, "Solo unsupported Vulture must reject Reaver");

        VultureDecisionContext reaverCtx = new VultureDecisionContext();
        reaverCtx.hp = 80;
        reaverCtx.hasEnemiesNearby = true;
        reaverCtx.onlyKiteableMelees = false;
        reaverCtx.simLose = false;
        reaverCtx.nearbyAlliedVultures = 3;
        reaverCtx.hasGoodTarget = true;
        reaverCtx.weaponCooldown = 0;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(reaverCtx));
    }

    @Test
    void squadSupport_engagesDragoonsAndTanksAndSupportsActiveSquadWhenWalled() {
        assertTrue(VultureTactics.canEngageHeavyOrReaver(UnitType.Protoss_Dragoon, false, 1, true));
        assertTrue(VultureTactics.canEngageHeavyOrReaver(UnitType.Protoss_Dragoon, false, 3, false));
        assertTrue(VultureTactics.canEngageHeavyOrReaver(UnitType.Terran_Siege_Tank_Siege_Mode, false, 1, true));
        assertTrue(VultureTactics.canEngageHeavyOrReaver(UnitType.Terran_Siege_Tank_Tank_Mode, false, 3, false));
        assertFalse(VultureTactics.canEngageHeavyOrReaver(UnitType.Protoss_Dragoon, false, 2, false));
        assertFalse(VultureTactics.canEngageHeavyOrReaver(UnitType.Terran_Siege_Tank_Siege_Mode, true, 4, true));

        double supportedDragoon = VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Dragoon, 100, 100, 140, 0.0, 14.0, false, false, 1, true);
        double supportedSiegeTank = VultureTactics.scoreVultureTarget(
                UnitType.Terran_Siege_Tank_Siege_Mode, 150, 150, 140, 24.0, 24.0, false, false, 2, true);
        assertTrue(supportedDragoon > 0.0);
        assertTrue(supportedSiegeTank > 0.0);

        // With friendly army support, !simLose, and good target, do NOT return EVADE_THREAT even near static threat
        VultureDecisionContext fightCtx = new VultureDecisionContext();
        fightCtx.hp = 80;
        fightCtx.hasEnemiesNearby = true;
        fightCtx.hasFriendlyArmySupport = true;
        fightCtx.simLose = false;
        fightCtx.hasGoodTarget = true;
        fightCtx.hasStaticDefenseThreat = true;
        fightCtx.onlyKiteableMelees = false;
        fightCtx.weaponCooldown = 0;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(fightCtx));

        fightCtx.weaponCooldown = 10;
        assertEquals(VultureAction.CHASE_TARGET, VultureTactics.decideAction(fightCtx));

        // No enemies, no viable raid path, active squad -> SUPPORT_SQUAD regardless of totalActiveVultures
        VultureDecisionContext supportCtx = new VultureDecisionContext();
        supportCtx.hp = 80;
        supportCtx.hasEnemiesNearby = false;
        supportCtx.hasViableRaidPath = false;
        supportCtx.hasActiveSquadToSupport = true;
        supportCtx.totalActiveVultures = 1;
        assertEquals(VultureAction.SUPPORT_SQUAD, VultureTactics.decideAction(supportCtx));

        supportCtx.totalActiveVultures = 5;
        assertEquals(VultureAction.SUPPORT_SQUAD, VultureTactics.decideAction(supportCtx));

        // Without active squad, fallback behavior in section 8 remains unchanged
        supportCtx.hasActiveSquadToSupport = false;
        supportCtx.totalActiveVultures = 1;
        assertEquals(VultureAction.MAP_CONTROL_SCOUT, VultureTactics.decideAction(supportCtx));
        supportCtx.totalActiveVultures = 5;
        assertEquals(VultureAction.RALLY_RAID_PACK, VultureTactics.decideAction(supportCtx));
    }

    @Test
    void vulturePack_crushesSingleDragoonInsteadOfEvadingOrKitingOutOfRange() {
        double packDragoonScore = VultureTactics.scoreVultureTarget(
                UnitType.Protoss_Dragoon, 100, 100, 280, 0.0, 22.0, false, false, 10, false);
        assertTrue(packDragoonScore > 8.0,
                "10 winning Vultures must score Dragoon > 8.0 even at 280px/groundThreat=22, got " + packDragoonScore);

        VultureDecisionContext packCtx = new VultureDecisionContext();
        packCtx.hp = 80;
        packCtx.hasEnemiesNearby = true;
        packCtx.onlyKiteableMelees = false;
        packCtx.simLose = false;
        packCtx.nearbyAlliedVultures = 10;
        packCtx.hasGoodTarget = true;
        packCtx.weaponCooldown = 0;
        assertEquals(VultureAction.ATTACK_TARGET, VultureTactics.decideAction(packCtx));

        packCtx.weaponCooldown = 15;
        assertEquals(VultureAction.CHASE_TARGET, VultureTactics.decideAction(packCtx),
                "Winning Vulture pack must close in on Dragoon during cooldown instead of kiting out of range");
    }

    @Test
    void activePatrolShotHold_preventsOneFrameKiteCancellation() {
        // Active Order.Patrol within 8 frames and weapon ready/nearly ready (cd <= 4) holds the patrol-shot
        assertTrue(VultureAgent.shouldHoldActivePatrolShot(true, 0, 0));
        assertTrue(VultureAgent.shouldHoldActivePatrolShot(true, 1, 2));
        assertTrue(VultureAgent.shouldHoldActivePatrolShot(true, 7, 4));

        // Not holding if order is no longer Patrol, burst expired (>= 8 frames), negative delta, or shot fired (cd > 4)
        assertFalse(VultureAgent.shouldHoldActivePatrolShot(false, 2, 0));
        assertFalse(VultureAgent.shouldHoldActivePatrolShot(true, 8, 0));
        assertFalse(VultureAgent.shouldHoldActivePatrolShot(true, -1, 0));
        assertFalse(VultureAgent.shouldHoldActivePatrolShot(true, 2, 5));
        assertFalse(VultureAgent.shouldHoldActivePatrolShot(true, 2, 30));
    }
}
