package ecgberht;

import ecgberht.Modules.MacroManager.MacroPosture;
import ecgberht.Agents.WorkerScoutAgent;
import ecgberht.BehaviourTrees.Build.ChooseBarracks;
import ecgberht.BehaviourTrees.Build.ChooseBunker;
import ecgberht.BehaviourTrees.Build.ChoosePosition;
import ecgberht.BehaviourTrees.Build.ChooseSupply;
import ecgberht.BehaviourTrees.Repair.CheckBuildingFlames;
import ecgberht.BehaviourTrees.mil.defense.CheckPerimeter;
import ecgberht.BehaviourTrees.mil.defense.SendDefenders;
import ecgberht.Util.RangedMicro;
import ecgberht.Util.Util;
import ecgberht.bweb.Station;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import bwapi.Race;
import bwapi.TilePosition;
import bwapi.UnitType;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

public class ScoutBunkerTurretRaidTest {

    @AfterEach
    void cleanup() {
        BuildingMap.resetStaticState();
    }

    @Test
    void ignoresALoneWorkerScoutInOurBase() {
        assertTrue(CheckPerimeter.shouldIgnoreScout(1, true, false));
        assertFalse(CheckPerimeter.shouldIgnoreScout(2, true, false));
        assertFalse(CheckPerimeter.shouldIgnoreScout(1, false, false));
    }

    @Test
    void defenseRemembersInvadersThatLeaveOurSight() {
        assertTrue(CheckPerimeter.isInvading(true, false, true, 0));
        assertTrue(CheckPerimeter.isInvading(false, false, true, 47));
        assertFalse(CheckPerimeter.isInvading(false, false, true, 48));
        assertFalse(CheckPerimeter.isInvading(false, false, false, 5), "Its last position is empty");
        assertFalse(CheckPerimeter.isInvading(false, true, true, 5), "A scout that leaves");
    }

    @Test
    void marineEjectsALoneScoutUnlessThereIsARush() {
        assertTrue(SquadManager.shouldEjectScout(true, false, false));
        assertFalse(SquadManager.shouldEjectScout(false, false, false), "No scout, or more enemies attack the base");
        assertFalse(SquadManager.shouldEjectScout(true, true, false), "Our own proxy rush");
        assertFalse(SquadManager.shouldEjectScout(true, false, true), "Enemy rush");
    }

    @Test
    void scvHitsBackAndDoesNotFollowAWorkerThatLeaves() {
        assertFalse(CheckPerimeter.shouldIgnoreScout(1, true, true));
        assertTrue(CheckPerimeter.isFighting(false, 1000, 1022), "Probes and Drones hit every 22 frames");
        assertFalse(CheckPerimeter.isFighting(true, 1000, 1022), "It walks away");
        assertFalse(CheckPerimeter.isFighting(false, 1000, 1048));
    }

    @Test
    void workerScout_retreatsForSurvivalBlocks12HatchAndRepokesSafely() {
        // Survival checks
        assertFalse(WorkerScoutAgent.shouldRetreatFromMain(55, false, false, 0, 0, false, false));
        assertFalse(WorkerScoutAgent.shouldRetreatFromMain(28, false, false, 0, 0, false, false));
        assertTrue(WorkerScoutAgent.shouldRetreatFromMain(28, false, false, 1, 0, false, false));
        assertTrue(WorkerScoutAgent.shouldRetreatFromMain(60, false, true, 0, 0, false, false));
        assertTrue(WorkerScoutAgent.shouldRetreatFromMain(60, false, false, 0, 0, true, false));
        assertTrue(WorkerScoutAgent.shouldRetreatFromMain(35, false, false, 0, 0, false, true));

        // 12-Hatch zero-mineral natural body-block
        assertTrue(WorkerScoutAgent.shouldBlockEnemyNatural(Race.Zerg, 24 * 90, 1, false, false, 0, 60, false));
        assertFalse(WorkerScoutAgent.shouldBlockEnemyNatural(Race.Zerg, 24 * 90, 2, false, false, 0, 60, false),
                "Stop blocking once natural Hatchery exists");
        assertFalse(WorkerScoutAgent.shouldBlockEnemyNatural(Race.Zerg, 24 * 90, 1, true, false, 0, 60, false),
                "Stop blocking once combat units appear");
        assertFalse(WorkerScoutAgent.shouldBlockEnemyNatural(Race.Zerg, 24 * 90, 1, false, true, 0, 60, false),
                "Stop blocking once Spawning Pool completes");
        assertFalse(WorkerScoutAgent.shouldBlockEnemyNatural(Race.Zerg, 24 * 90, 1, false, false, 24 * 25, 60, false),
                "Cap block duration so scout returns to check tech");
        assertFalse(WorkerScoutAgent.shouldBlockEnemyNatural(Race.Protoss, 24 * 90, 1, false, false, 0, 60, false));

        // Attack lone Zerg Drone at natural during 12-Hatch block (SCV 60 HP beats Drone 40 HP)
        assertTrue(WorkerScoutAgent.shouldAttackNaturalDrone(60, 1, false, 48.0, 40));
        assertTrue(WorkerScoutAgent.shouldAttackNaturalDrone(35, 1, false, 120.0, 20));
        assertFalse(WorkerScoutAgent.shouldAttackNaturalDrone(60, 2, false, 48.0, 40),
                "Do not take 1v2 against multiple Drones");
        assertFalse(WorkerScoutAgent.shouldAttackNaturalDrone(60, 1, true, 48.0, 40),
                "Do not fight Drone when Zerglings/combat units are present");
        assertFalse(WorkerScoutAgent.shouldAttackNaturalDrone(28, 1, false, 48.0, 25),
                "Retreat at low HP to preserve scout");
        assertFalse(WorkerScoutAgent.shouldAttackNaturalDrone(60, 1, false, 220.0, 40),
                "Do not chase Drone far away from the natural");

        // Safe re-poke and escape vector
        assertFalse(WorkerScoutAgent.shouldRepokeMain(24 * 10, false, 24 * 180));
        assertTrue(WorkerScoutAgent.shouldRepokeMain(24 * 22, false, 24 * 180));
        assertFalse(WorkerScoutAgent.shouldRepokeMain(24 * 30, true, 24 * 180));

        // Passive mining workers close to scout are NOT hostile (stops premature Venator retreat)
        assertFalse(WorkerScoutAgent.isEnemyWorkerHostileToScout(false, false, false, 48.0));
        assertTrue(WorkerScoutAgent.isEnemyWorkerHostileToScout(true, false, false, 120.0));
        assertTrue(WorkerScoutAgent.isEnemyWorkerHostileToScout(false, true, false, 96.0));
        assertTrue(WorkerScoutAgent.isEnemyWorkerHostileToScout(false, false, true, 56.0));
        assertFalse(WorkerScoutAgent.isEnemyWorkerHostileToScout(false, false, true, 96.0));

        // Hold-outside natural peek respects escape-commit lock and 320px threat clearance (stops MicRobot ping-pong)
        assertFalse(WorkerScoutAgent.shouldPeekNaturalFromOutside(1, 24 * 20, 50, false, 240.0, 3100, 3000),
                "Do not peek natural while threat is still within 320px");
        assertFalse(WorkerScoutAgent.shouldPeekNaturalFromOutside(1, 24 * 20, 50, false, 500.0, 3080, 3100),
                "Respect escape commit timer before peeking natural");
        assertTrue(WorkerScoutAgent.shouldPeekNaturalFromOutside(1, 24 * 20, 50, false, 400.0, 3100, 3100));

        // SCV scout timing: wait for 7 SCVs on 3-4p maps (never frame 7 / 4 SCVs) and Supply Depot on 2p maps
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckScout.shouldLaunchScvScout(4, 4, 0, false, false, true));
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckScout.shouldLaunchScvScout(4, 6, 0, false, false, true));
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckScout.shouldLaunchScvScout(4, 7, 0, false, false, true));
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckScout.shouldLaunchScvScout(2, 8, 0, false, false, true));
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckScout.shouldLaunchScvScout(2, 8, 1, false, false, true));
    }

    @Test
    void zergTimingAndEarlyLurkerDetection_workWithoutFullMineralExploration() {
        // 4/5-Pool: completed Pool at 01:55 even if minerals not fully explored
        assertEquals(IntelligenceAgency.EnemyStrats.EarlyPool,
                IntelligenceAgency.classifyZergOpening(24 * 115, true, true, 0, 1, 8, 0, false));
        // 9-Pool (like Sijia Xu): Pool finishes around 02:10 -> detected at 02:20 even if minerals not all explored
        assertEquals(IntelligenceAgency.EnemyStrats.NinePool,
                IntelligenceAgency.classifyZergOpening(24 * 140, true, true, 0, 1, 9, 0, false));
        // 9-Pool via early Zerglings at 02:35 on 1 base
        assertEquals(IntelligenceAgency.EnemyStrats.NinePool,
                IntelligenceAgency.classifyZergOpening(24 * 155, false, false, -1, 1, 10, 4, false));
        // 12-Pool: started at frame 2,201, seen while it is built, just finished or with its first Zerglings
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown,
                IntelligenceAgency.classifyZergOpening(2280, true, false, 1121, 1, 10, 0, true));
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown,
                IntelligenceAgency.classifyZergOpening(3410, true, true, 0, 1, 11, 0, false));
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown,
                IntelligenceAgency.classifyZergOpening(3852, true, true, 0, 1, 11, 4, false));
        // Overpool: started at frame 1,809
        assertEquals(IntelligenceAgency.EnemyStrats.NinePool,
                IntelligenceAgency.classifyZergOpening(2280, true, false, 729, 1, 9, 0, false));
        // 12-Hatch: 2 bases at 02:20
        assertEquals(IntelligenceAgency.EnemyStrats.FastHatch,
                IntelligenceAgency.classifyZergOpening(24 * 140, false, false, -1, 2, 11, 0, true));
        // Hatch-before-Pool started at 02:07 (finishes ~02:57) must NOT trigger EarlyPool/NinePool
        // even if scout only saw 6-8 drones while exploring minerals once
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown,
                IntelligenceAgency.classifyZergOpening(24 * 127, true, false, 24 * 50, 1, 6, 0, true));
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown,
                IntelligenceAgency.classifyZergOpening(24 * 135, true, false, 24 * 42, 1, 8, 0, true));

        // Historical naughty assumption clears once scouting disproves early pool
        assertTrue(IntelligenceAgency.shouldClearNaughtyAssumption(24 * 127, true, false, 24 * 50, 1, 0));
        assertTrue(IntelligenceAgency.shouldClearNaughtyAssumption(24 * 140, false, false, -1, 2, 0));
        assertTrue(IntelligenceAgency.shouldClearNaughtyAssumption(24 * 170, false, false, -1, 1, 0));
        assertFalse(IntelligenceAgency.shouldClearNaughtyAssumption(24 * 120, true, false, 24 * 10, 1, 0));
        assertFalse(IntelligenceAgency.shouldClearNaughtyAssumption(24 * 140, false, false, -1, 1, 2));

        // Early Lurker Rush detection (NLPRbot: Lair @ 02:23 + Hydra Den @ 02:52)
        assertTrue(IntelligenceAgency.isEarlyLurkerThreat(24 * 180, true, true, false, 1));
        assertTrue(IntelligenceAgency.isEarlyLurkerThreat(24 * 200, true, false, false, 1));
        assertFalse(IntelligenceAgency.isEarlyLurkerThreat(24 * 240, true, false, false, 2),
                "2-base Hydra Den without Lair is standard Hydra, not instant Lurker");
        assertTrue(IntelligenceAgency.isEarlyLurkerThreat(24 * 360, true, true, false, 2));
        assertTrue(IntelligenceAgency.isEarlyLurkerThreat(24 * 600, false, false, true, 3));
    }

    @Test
    void expandedBunkers_stopPullingMarinesToMainAndBuildForwardNaturalBunker() {
        // Once expanded to natural, main bunker is obsolete unless enemies threaten it directly
        assertTrue(RangedMicro.isObsoleteMainBunker(true, true, false, 600.0));
        assertFalse(RangedMicro.isObsoleteMainBunker(true, false, true, 120.0));
        assertFalse(RangedMicro.isObsoleteMainBunker(false, true, false, 100.0));

        // Obsolete main bunker ignores globalDefense & enemyIsRushing flags
        assertFalse(RangedMicro.shouldGarrisonBunker(false, true, true, false, true));
        // Still garrisons if enemies are actually attacking/approaching the main bunker itself
        assertTrue(RangedMicro.shouldGarrisonBunker(true, false, false, false, true));
        assertTrue(RangedMicro.shouldGarrisonBunker(false, false, false, true, true));

        // Natural bunker continues to pre-garrison normally
        assertTrue(RangedMicro.shouldGarrisonBunker(false, false, true, false, false));

        // Forward natural bunker allowed when expanding with only a main bunker
        assertTrue(ChooseBunker.shouldBuildForwardNaturalBunker(1, 2, false, true, false));
        assertTrue(ChooseBunker.shouldBuildForwardNaturalBunker(1, 1, true, true, false));
        assertFalse(ChooseBunker.shouldBuildForwardNaturalBunker(1, 2, false, true, true));
        assertFalse(ChooseBunker.shouldBuildForwardNaturalBunker(2, 2, false, true, false));

        // Do not feed a natural bunker under active Zergling threat on 1 base
        assertFalse(RangedMicro.shouldPlaceBunkerAtNatural(true, false, true, false, 1, false, false, true, true));
    }

    @Test
    void perimeterTurretsBlacklistBackoffAndAirHarassRecall_preventClumpingAndAttackAbort() {
        // Mineral turret scoring penalizes map-edge & back-of-mineral traps vs clean interior spots
        double goodInterior = Station.scoreMineralTurretCandidate(110.0, 155.0, 180.0, false);
        double mapBorderTrap = Station.scoreMineralTurretCandidate(95.0, 240.0, 180.0, true);
        assertTrue(goodInterior < mapBorderTrap, "Interior mineral turret should beat map-edge back-of-minerals tile");

        // Spacing and exposed building anchor selection
        TilePosition t1 = new TilePosition(60, 10);
        assertFalse(ChoosePosition.isWellSpacedFromTurrets(new TilePosition(62, 11), Collections.singletonList(t1), 4.5));
        assertTrue(ChoosePosition.isWellSpacedFromTurrets(new TilePosition(66, 10), Collections.singletonList(t1), 4.5));

        TilePosition covered = new TilePosition(62, 12);
        TilePosition exposed = new TilePosition(72, 20);
        assertEquals(exposed, ChoosePosition.pickMostExposedTurretAnchor(
                Arrays.asList(covered, exposed), Collections.singletonList(t1), 6.0));

        // Escalating blacklist backoff (stops 19x turret retries)
        TilePosition badTurret = new TilePosition(9, 33);
        BuildingMap.blacklistPlacementWithBackoff(badTurret, UnitType.Terran_Missile_Turret, 1000, 24 * 90);
        assertTrue(BuildingMap.isPlacementBlacklisted(badTurret, UnitType.Terran_Missile_Turret, 1000 + 24 * 89));
        assertFalse(BuildingMap.isPlacementBlacklisted(badTurret, UnitType.Terran_Missile_Turret, 1000 + 24 * 90));
        // 2nd failure -> 3x duration (270s)
        BuildingMap.blacklistPlacementWithBackoff(badTurret, UnitType.Terran_Missile_Turret, 5000, 24 * 90);
        assertTrue(BuildingMap.isPlacementBlacklisted(badTurret, UnitType.Terran_Missile_Turret, 5000 + 24 * 200));
        // 3rd failure -> 10x duration (900s)
        BuildingMap.blacklistPlacementWithBackoff(badTurret, UnitType.Terran_Missile_Turret, 12000, 24 * 90);
        assertTrue(BuildingMap.isPlacementBlacklisted(badTurret, UnitType.Terran_Missile_Turret, 12000 + 24 * 800));

        // Do not abort a cross-map attack for <=4 Mutalisks already covered by Missile Turrets
        assertEquals(6, SendDefenders.defendersAgainst(0));
        assertEquals(6, SendDefenders.defendersAgainst(4));
        assertEquals(12, SendDefenders.defendersAgainst(8));
        assertEquals(16, SendDefenders.defendersAgainstDarkTemplars(2));
        assertEquals(6, SendDefenders.defendersAgainstZealots(1));
        assertEquals(12, SendDefenders.defendersAgainstZealots(6));
        assertTrue(SendDefenders.needScvsAgainstZealots(1, 2 * UnitType.Terran_Marine.supplyRequired()));
        assertFalse(SendDefenders.needScvsAgainstZealots(1, 3 * UnitType.Terran_Marine.supplyRequired()));
        assertFalse(SendDefenders.isHopelessForScvs(1, 0));
        assertTrue(SendDefenders.isHopelessForScvs(2, 0));
        assertTrue(SendDefenders.isHopelessForScvs(0, 1));
        assertFalse(SendDefenders.shouldRecallFarSquadForAirHarass(true, 3, true, false, 2000.0));
        // Local squad still defends
        assertTrue(SendDefenders.shouldRecallFarSquadForAirHarass(true, 3, true, false, 900.0));
        // Uncovered Mutalisks or ground invaders still trigger recall
        assertTrue(SendDefenders.shouldRecallFarSquadForAirHarass(true, 3, false, false, 2000.0));
        assertTrue(SendDefenders.shouldRecallFarSquadForAirHarass(false, 3, true, false, 2000.0));
    }

    @Test
    void smartExpansionSelectionAndMultiProngRaidTargeting_avoidMeatgrinderAndContestedDirection() {
        // Expansion scoring: natural always wins first when safe
        double natScore = ChoosePosition.scoreExpansionCandidate(600, 2400, 2400, 0, true, false, true);
        double safeThird = ChoosePosition.scoreExpansionCandidate(1200, 3200, 3000, 0, false, false, true);
        double enemySideThird = ChoosePosition.scoreExpansionCandidate(1100, 1200, 1000, 0, false, false, true);
        double destroyedThird = ChoosePosition.scoreExpansionCandidate(1100, 3200, 3000, 0, false, true, true);
        assertTrue(natScore < safeThird);
        assertTrue(safeThird < enemySideThird, "3rd base away from enemy should beat closer expansion toward enemy");
        assertTrue(safeThird < destroyedThird, "Safe expansion should beat recently destroyed CC site");

        // Do not skip natural for 3rd base on transient !isBuildable while on 1 CC without enemy building
        assertFalse(ChoosePosition.shouldSkipExpansionForUnbuildableTile(true, 1, true, false, false, false));
        assertTrue(ChoosePosition.shouldSkipExpansionForUnbuildableTile(true, 1, true, false, true, false));
        assertTrue(ChoosePosition.shouldSkipExpansionForUnbuildableTile(true, 1, true, false, false, true));
        assertTrue(ChoosePosition.shouldSkipExpansionForUnbuildableTile(false, 1, true, false, false, false));

        // Destroyed CC cooldown tracking
        TilePosition lostThird = new TilePosition(5, 36);
        BuildingMap.markDestroyedCCBase(lostThird, 10000, 24 * 60 * 3);
        assertTrue(BuildingMap.isBaseRecentlyDestroyed(lostThird, 10000 + 24 * 60));
        assertFalse(BuildingMap.isBaseRecentlyDestroyed(lostThird, 10000 + 24 * 60 * 3));

        // Attack target scoring: unprotected outer Hatchery beats closer heavily fortified Hatchery
        double fortifiedClose = Util.scoreAttackTarget(8.0, 1400.0, 4, 10, true, false);
        double unprotectedFar = Util.scoreAttackTarget(8.0, 2200.0, 0, 0, true, false);
        assertTrue(unprotectedFar > fortifiedClose, "Unprotected outer Hatchery should outscore fortified meatgrinder");

        double raidFortified = Util.scoreAttackTarget(8.0, 1400.0, 3, 6, true, true);
        double raidSoft = Util.scoreAttackTarget(8.0, 2600.0, 0, 1, true, true);
        assertTrue(raidSoft > raidFortified, "Raid squad should strongly prefer soft outer expansion");

        // Floating buildings: never for Vultures and Tanks, last for squads that can shoot up
        double floating = Util.scoreAttackTarget(8.0, 128.0, 0, 0, true, false);
        double farDepot = Util.scoreAttackTarget(3.0, 6000.0, 4, 10, false, false);
        assertEquals(0.0, Util.scoreFloatingBuilding(floating, false, false));
        assertTrue(Util.scoreFloatingBuilding(floating, false, true) > 0.0);
        assertTrue(Util.scoreFloatingBuilding(floating, false, true) < farDepot);
        assertEquals(floating, Util.scoreFloatingBuilding(floating, true, true));

        // Multi-prong raid dispatch conditions
        assertTrue(GameState.shouldDispatchRaidSquad(2, 6, 18, 3, false, false));
        assertFalse(GameState.shouldDispatchRaidSquad(1, 6, 18, 3, false, false));
        assertFalse(GameState.shouldDispatchRaidSquad(2, 6, 18, 1, false, false));
        assertFalse(GameState.shouldDispatchRaidSquad(2, 2, 18, 3, false, false));
        assertFalse(GameState.shouldDispatchRaidSquad(2, 6, 18, 3, false, true));

        // Repair anti-spam guard
        assertFalse(CheckBuildingFlames.shouldIssueRepairCommand(true, false, false, 100));
        assertFalse(CheckBuildingFlames.shouldIssueRepairCommand(false, true, false, 100));
        assertFalse(CheckBuildingFlames.shouldIssueRepairCommand(false, false, true, 100));
        assertFalse(CheckBuildingFlames.shouldIssueRepairCommand(false, false, false, 10));
        assertTrue(CheckBuildingFlames.shouldIssueRepairCommand(false, false, false, 18));

        // More SCVs repair the Bunker when more Zerglings come
        assertEquals(0, CheckBuildingFlames.repairersAgainst(0));
        assertEquals(1, CheckBuildingFlames.repairersAgainst(2));
        assertEquals(4, CheckBuildingFlames.repairersAgainst(8));
        assertEquals(6, CheckBuildingFlames.repairersAgainst(20));

        // Multi-SCV defensive repair scaling for Bunkers, Missile Turrets, and Command Centers
        assertEquals(0, CheckBuildingFlames.computeDesiredRepairers(false, true, false, 200, 200, false, false, false));
        assertEquals(1, CheckBuildingFlames.computeDesiredRepairers(false, true, false, 180, 200, false, false, false));
        assertEquals(2, CheckBuildingFlames.computeDesiredRepairers(false, true, false, 180, 200, true, false, false),
                "Turret under active attack gets 2 SCVs to survive Mutalisks/Wraiths");
        assertEquals(2, CheckBuildingFlames.computeDesiredRepairers(false, true, false, 120, 200, false, false, false));
        assertEquals(3, CheckBuildingFlames.computeDesiredRepairers(true, false, false, 180, 350, true, true, false));
        assertEquals(2, CheckBuildingFlames.computeDesiredRepairers(false, false, true, 1000, 1500, true, false, false));

        // Stuck repairer timeout releases idle/unreachable SCVs
        assertFalse(CheckBuildingFlames.isRepairerStuck(24 * 15, true, false, 150.0));
        assertFalse(CheckBuildingFlames.isRepairerStuck(24 * 8, false, true, 150.0));
        assertTrue(CheckBuildingFlames.isRepairerStuck(24 * 12, false, true, 48.0));
        assertTrue(CheckBuildingFlames.isRepairerStuck(24 * 12, false, false, 150.0));

        // FinishBuilding workerTask grace prevents instant stop/idle loop while SCV walks to resume building
        assertFalse(GameState.shouldReleaseWorkerTask(true, true, false, false, false, 5),
                "Keep workerTask while SCV is walking to unfinished building");
        assertFalse(GameState.shouldReleaseWorkerTask(true, true, false, false, true, 10),
                "Respect 24-frame latency grace after FinishBuilding rightClick");
        assertTrue(GameState.shouldReleaseWorkerTask(true, true, false, false, true, 24),
                "Release if SCV actually went idle after grace period");
        assertFalse(GameState.shouldReleaseWorkerTask(true, true, false, true, false, 200));
        assertTrue(GameState.shouldReleaseWorkerTask(true, true, true, false, false, 5));

        // Orphan idle SCV recovery sweep
        assertTrue(GameState.isOrphanIdleWorker(true, true, false, false));
        assertFalse(GameState.isOrphanIdleWorker(true, true, false, true));
        assertFalse(GameState.isOrphanIdleWorker(true, false, false, false));
        assertFalse(GameState.isOrphanIdleWorker(true, true, true, false));

        // ProxyEightRax / ProxyBBS SCV militia pull timing (ProxyEightRax pulls at 1 Marine to hit before 03:20 Sunken)
        assertFalse(GameState.shouldPullProxyMilitia("ProxyEightRax", 1, 1, 0, false));
        assertTrue(GameState.shouldPullProxyMilitia("ProxyEightRax", 1, 1, 1, false));
        assertTrue(GameState.shouldPullProxyMilitia("ProxyEightRax", 1, 1, 2, false));
        assertFalse(GameState.shouldPullProxyMilitia("ProxyBBS", 1, 2, 2, false));
        assertFalse(GameState.shouldPullProxyMilitia("ProxyBBS", 2, 2, 1, false));
        assertTrue(GameState.shouldPullProxyMilitia("ProxyBBS", 2, 2, 2, false));
        assertTrue(GameState.shouldPullProxyMilitia("ProxyEightRax", 1, 1, 0, true));
    }

    @Test
    void rivalOnOneBaseWithMoreArmyIsPressing() {
        assertTrue(GameState.isRivalPressing(1, MacroPosture.ARMY_FIRST));
        assertFalse(GameState.isRivalPressing(1, MacroPosture.STANDARD_MACRO)); // passive
        assertFalse(GameState.isRivalPressing(2, MacroPosture.ARMY_FIRST)); // it expanded too
    }

    @Test
    void supplyBufferSafePlacementHomeRaxAndLurkerBioMechTransition_fixNlprbotLosses() {
        // Supply depot proactive buffer (BWAPI doubled supply: 1 SCV=2, 1 Depot=16)
        assertFalse(ChooseSupply.shouldBuildSupplyDepot(14, 20, 0, 1, 0, 0, 0, 100, false));
        assertTrue(ChooseSupply.shouldBuildSupplyDepot(16, 20, 0, 1, 0, 0, 0, 100, false),
                "8/10 supply should start 1st Depot to avoid 10/10 block");
        assertFalse(ChooseSupply.shouldBuildSupplyDepot(18, 20, 1, 1, 0, 0, 0, 100, false),
                "Do not double-build Depot on 1 base while 1st Depot is already underway");
        assertTrue(ChooseSupply.shouldBuildSupplyDepot(28, 36, 0, 1, 1, 0, 0, 150, false),
                "14/18 with 1 CC + 1 Rax should start 2nd Depot before 18/18 block");
        assertTrue(ChooseSupply.shouldBuildSupplyDepot(40, 52, 0, 1, 2, 0, 0, 200, false),
                "20/26 with 1 CC + 2 Rax should start 3rd Depot before 26/26 block");
        assertTrue(ChooseSupply.shouldBuildSupplyDepot(64, 68, 1, 2, 3, 0, 0, 350, false),
                "2 CC + 3 Rax near cap can start 2nd concurrent Depot");

        // Positional enemy ground threat guard (stops suicidal Bunkers & Turrets under Lurker/Tank fire)
        assertTrue(ChoosePosition.isTileUnderEnemyGroundThreat(192.0, UnitType.Zerg_Lurker, 24 * 10));
        assertTrue(ChoosePosition.isTileUnderEnemyGroundThreat(240.0, UnitType.Zerg_Lurker, 24 * 35),
                "Remember burrowed Lurkers up to 45s");
        assertFalse(ChoosePosition.isTileUnderEnemyGroundThreat(288.0, UnitType.Zerg_Lurker, 24 * 5),
                "Turret at 9 tiles (288px) is safely outside 6-tile Lurker spine yet inside 11-tile detection");
        assertFalse(ChoosePosition.isTileUnderEnemyGroundThreat(100.0, UnitType.Zerg_Mutalisk, 0),
                "Flyers do not block Turret placement");
        assertTrue(ChoosePosition.isTileUnderEnemyGroundThreat(384.0, UnitType.Terran_Siege_Tank_Siege_Mode, 24 * 20));
        assertFalse(ChoosePosition.isTileUnderEnemyGroundThreat(160.0, UnitType.Zerg_Zergling, 24 * 20),
                "Stale mobile ground units (>12s) expire");

        // Skip empty Bunker past 03:30 with 0 bio units (except early pool rush before 04:00)
        assertTrue(ChooseBunker.shouldSkipEmptyBunker(24 * 220, 0, false));
        assertFalse(ChooseBunker.shouldSkipEmptyBunker(24 * 220, 0, true));
        assertFalse(ChooseBunker.shouldSkipEmptyBunker(24 * 220, 2, false));
        assertFalse(ChooseBunker.shouldSkipEmptyBunker(24 * 150, 0, false));

        // Against an early Pool the Bunker goes before the Depot, and its SCV leaves before the Barracks finishes
        assertTrue(ChooseSupply.bunkerGoesFirst(1, 0, 2));
        assertTrue(ChooseSupply.bunkerGoesFirst(2, 0, 6));
        assertFalse(ChooseSupply.bunkerGoesFirst(2, 0, 2), "No room for Marines");
        assertFalse(ChooseSupply.bunkerGoesFirst(2, 1, 6));
        assertTrue(ChooseBunker.canSendBuilder(1, false, 1000));
        assertTrue(ChooseBunker.canSendBuilder(0, true, 100));
        assertFalse(ChooseBunker.canSendBuilder(0, true, 600));
        assertFalse(ChooseBunker.canSendBuilder(0, false, 100));

        // Stranded mid-map proxy Barracks does not count as a home Barracks after exiting proxy
        assertEquals(1, ChooseBarracks.countEffectiveBarracks(1, 1, true));
        assertEquals(0, ChooseBarracks.countEffectiveBarracks(1, 1, false));
        assertEquals(2, ChooseBarracks.countEffectiveBarracks(3, 1, false));

        // FullBio / BioGreedyFE -> BioMech transition on Lurker tech once Academy + 2 Rax are up
        assertTrue(StrategyManager.shouldTransitionBioToBioMechForLurkers("FullBio", Race.Zerg, true, 1, 2));
        assertTrue(StrategyManager.shouldTransitionBioToBioMechForLurkers("BioGreedyFE", Race.Zerg, true, 1, 2));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("FullBio", Race.Zerg, true, 0, 2));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("FullBio", Race.Zerg, true, 1, 1));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("BioMech", Race.Zerg, true, 1, 2));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("FullBio", Race.Protoss, true, 1, 2));
    }

    @Test
    void tscmoop2ReplayFixes_stopGasDeadlockRegroupPingPongAndMechMineralBanking() {
        // Per-refinery gas eviction: never evict from an under-saturated refinery (assigned <= target)
        assertFalse(GameState.shouldEvictGasWorker(1, 2, false));
        assertFalse(GameState.shouldEvictGasWorker(2, 2, false));
        assertTrue(GameState.shouldEvictGasWorker(3, 2, false));
        assertFalse(GameState.shouldEvictGasWorker(3, 2, true),
                "Wait until SCV exits geyser before pulling off gas");

        // updateAttack() must not overwrite REGROUP or DEFENSE squads back into ATTACK
        assertFalse(GameState.canOverwriteSquadStatusWithAttack(Squad.Status.REGROUP));
        assertFalse(GameState.canOverwriteSquadStatusWithAttack(Squad.Status.DEFENSE));
        assertFalse(GameState.canOverwriteSquadStatusWithAttack(Squad.Status.CONTAIN));
        assertTrue(GameState.canOverwriteSquadStatusWithAttack(Squad.Status.IDLE));
        assertTrue(GameState.canOverwriteSquadStatusWithAttack(Squad.Status.ADVANCE));
        assertTrue(GameState.canOverwriteSquadStatusWithAttack(Squad.Status.ATTACK));

        // FullMech scales Factories when banking 500+/650+ minerals even with only 100-150 gas
        ecgberht.Modules.MacroManager mm = new ecgberht.Modules.MacroManager();
        ecgberht.Modules.MacroManager.MacroContext ctx = new ecgberht.Modules.MacroManager.MacroContext();
        ctx.stratName = "FullMech";
        ctx.facPerCC = 2;
        ctx.availMinerals = 700;
        ctx.availGas = 120;
        ctx.idleFactories = 0;
        ctx.pendingFactories = 0;
        ctx.supplyLeft = 10;
        assertTrue(mm.shouldBuildDuplicateFactory(ctx, 2, 4),
                "FullMech banking 700m/120g should scale to 3rd Factory");
        assertTrue(mm.shouldBuildDuplicateFactory(ctx, 4, 4),
                "FullMech banking 700m/120g at nominal cap should allow overflow Factory");

        // Post-proxy / rush recovery first Refinery timing (never stall past 03:30 waiting for 18 supply)
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseRefinery.reachedFirstRefineryTiming(28, 36, 24 * 120, false, 0));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseRefinery.reachedFirstRefineryTiming(28, 36, 24 * 210, false, 0));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseRefinery.reachedFirstRefineryTiming(28, 36, 24 * 240, true, 0));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseRefinery.reachedFirstRefineryTiming(28, 36, 24 * 240, false, 1));

        // Zerg air Goliath scaling (covers Spire + Mutalisk mass + Guardians)
        assertEquals(0, IntelligenceAgency.computeDesiredZergGoliaths(false, 0, 0));
        assertEquals(4, IntelligenceAgency.computeDesiredZergGoliaths(true, 0, 0));
        assertEquals(13, IntelligenceAgency.computeDesiredZergGoliaths(true, 12, 0));
        assertEquals(24, IntelligenceAgency.computeDesiredZergGoliaths(true, 30, 4));

        // Early rush window expires once stabilized (04:00 with bunker/army, 03:45 vs tech, hard cap 05:00)
        assertTrue(IntelligenceAgency.isEarlyRushStillActive(24 * 150, true, 3, false, false));
        assertFalse(IntelligenceAgency.isEarlyRushStillActive(24 * 60 * 5 + 1, true, 3, false, false));
        assertFalse(IntelligenceAgency.isEarlyRushStillActive(24 * 60 * 4, true, 6, true, false));
        assertFalse(IntelligenceAgency.isEarlyRushStillActive(24 * 230, true, 6, true, true));

        // Late 1-base natural expand recovery past 06:00
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseExpand.shouldForceLateNaturalExpand(
                "FullBio", 1, 24 * 60 * 6, 10, 400, false, false, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseExpand.shouldForceLateNaturalExpand(
                "FullBio", 2, 24 * 60 * 6, 10, 400, false, false, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseExpand.shouldForceLateNaturalExpand(
                "FullBio", 1, 24 * 60 * 6, 10, 400, true, false, false));

        // Natural still beats naked 3rd base if only 1 stray scout/Muta was seen nearby
        double natWith1Scout = ChoosePosition.scoreExpansionCandidate(600, 2400, 2400, 1, true, false, true);
        double thirdBase = ChoosePosition.scoreExpansionCandidate(1200, 3200, 3000, 0, false, false, true);
        assertTrue(natWith1Scout < thirdBase, "Natural with 1 stray threat should still beat unguarded 3rd base");

        // updateAttack() preserves ADVANCE instead of forcing 1-frame ADVANCE <-> ATTACK ping-pong
        assertEquals(Squad.Status.ADVANCE, GameState.nextStatusAfterAttackOrder(Squad.Status.ADVANCE));
        assertEquals(Squad.Status.ATTACK, GameState.nextStatusAfterAttackOrder(Squad.Status.IDLE));
        assertEquals(Squad.Status.ATTACK, GameState.nextStatusAfterAttackOrder(Squad.Status.ATTACK));
    }

    @Test
    void aiide2026AndNovaFixes_stuckBuilderTvPDtAndRebuildGuards() {
        // Stuck builder SCVs abort after 28s for local buildings and 60s for CC/proxy
        assertFalse(ecgberht.BehaviourTrees.Build.Build.shouldAbortStuckAssignment(24 * 20, false, false));
        assertTrue(ecgberht.BehaviourTrees.Build.Build.shouldAbortStuckAssignment(24 * 28, false, false));
        assertFalse(ecgberht.BehaviourTrees.Build.Build.shouldAbortStuckAssignment(24 * 35, true, false));
        assertTrue(ecgberht.BehaviourTrees.Build.Build.shouldAbortStuckAssignment(24 * 60, true, false));
        assertFalse(ecgberht.BehaviourTrees.Build.Build.shouldAbortStuckAssignment(24 * 35, false, true));
        assertTrue(ecgberht.BehaviourTrees.Build.Build.shouldAbortStuckAssignment(24 * 60, false, true));

        // Urgent late 1-base natural expand saving past 06:00
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseExpand.shouldSaveForLateNaturalExpand(
                "BioMech", 1, 24 * 60 * 6, 12, 200, false, false, false, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseExpand.shouldSaveForLateNaturalExpand(
                "BioMech", 1, 24 * 60 * 6, 12, 200, false, false, true, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseExpand.shouldSaveForLateNaturalExpand(
                "ProxyEightRax", 1, 24 * 60 * 6, 12, 200, false, false, false, false));

        // Proactive TvP Engineering Bay vs Citadel/Templar Archives or 05:00 2-base timing
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 240, true, true, true, 1));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 300, true, true, false, 2));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 200, true, true, false, 2));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 300, false, true, true, 2));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, true, 24 * 330, true, true, true, 2));
        // Nexus-first without Citadel: blind anti-DT Bay delayed from 05:00 to 06:15
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 304, true, true, false, 2, true, 0));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 375, true, true, false, 2, true, 0));
        // Scouted Citadel still triggers immediately
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 250, true, true, true, 2, true, 0));
        // Dragoons use the gas that Dark Templar need, so each one seen delays the blind Bay
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 244, true, true, false, 1, false, 0));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 245, true, true, false, 1, false, 0));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 245, true, true, false, 1, false, 1));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseBay.needsProactiveTvPBay(Race.Protoss, false, 24 * 320, true, true, false, 1, false, 8));

        // Urgent Science Facility yields when under active base attack with low minerals/army
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseScience.shouldAllowUrgentScienceFacility(true, false, 200, 8));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseScience.shouldAllowUrgentScienceFacility(true, true, 200, 14));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseScience.shouldAllowUrgentScienceFacility(true, true, 400, 8));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseScience.shouldAllowUrgentScienceFacility(true, true, 400, 15));

        // Dark Templar threat guard and heavy air flock turret guard
        assertTrue(ChoosePosition.isTileUnderEnemyGroundThreat(180.0, UnitType.Protoss_Dark_Templar, 24 * 20));
        assertFalse(ChoosePosition.isTileUnderEnemyGroundThreat(260.0, UnitType.Protoss_Dark_Templar, 24 * 5));
        assertTrue(ChoosePosition.isTileUnderHeavyAirFlock(6, 1));
        assertFalse(ChoosePosition.isTileUnderHeavyAirFlock(6, 4));
        assertFalse(ChoosePosition.isTileUnderHeavyAirFlock(3, 0));
        // Carriers have canAttack()==false in BWAPI but must block feeding turrets under them
        assertEquals(4, ChoosePosition.airFlockThreatWeight(UnitType.Protoss_Carrier));
        assertEquals(4, ChoosePosition.airFlockThreatWeight(UnitType.Terran_Battlecruiser));
        assertEquals(2, ChoosePosition.airFlockThreatWeight(UnitType.Zerg_Guardian));
        assertEquals(1, ChoosePosition.airFlockThreatWeight(UnitType.Zerg_Mutalisk));
        assertEquals(1, ChoosePosition.airFlockThreatWeight(UnitType.Protoss_Interceptor));
        assertEquals(0, ChoosePosition.airFlockThreatWeight(UnitType.Protoss_Corsair));
        assertEquals(0, ChoosePosition.airFlockThreatWeight(UnitType.Zerg_Overlord));
        assertTrue(ChoosePosition.isTileUnderHeavyAirFlock(
                ChoosePosition.airFlockThreatWeight(UnitType.Protoss_Carrier), 1));

        // Proactive choke Missile Turret in TvP (05:15+) and TvZ (04:30+)
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 315, 0));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 240, 0));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 315, 2));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Zerg, false, 24 * 270, 0));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, true, 24 * 350, 0));
        // Nexus-first Protoss without Citadel: no blind choke turret at 05:15
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 330, 0, true, 0));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 390, 0, true, 0));
        // The first one comes earlier without Dragoons in sight, and the second one is for the main
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 290, 1, false, 0));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 290, 2, false, 0));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 280, 1, false, 1));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 270, 1, false, 1));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseTurret.needsProactiveChokeTurret(Race.Protoss, false, 24 * 280, 0, false, 1));

        // Urgent ComSat (allows 2nd ComSat under cloaked threat) & SCV yield for 1st ComSat
        assertTrue(ecgberht.BehaviourTrees.AddonBuild.ChooseComsatStation.shouldAllowUrgentComsat(false, false, 18));
        assertFalse(ecgberht.BehaviourTrees.AddonBuild.ChooseComsatStation.shouldAllowUrgentComsat(true, false, 25));
        assertTrue(ecgberht.BehaviourTrees.AddonBuild.ChooseComsatStation.shouldAllowUrgentComsat(true, true, 25));
        assertTrue(ecgberht.BehaviourTrees.Training.ChooseSCV.shouldYieldCCForFirstComsat(true, true, true, false, 20, 100, 36, true));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseSCV.shouldYieldCCForFirstComsat(true, true, true, false, 20, 100, 50, true));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseSCV.shouldYieldCCForFirstComsat(true, true, true, true, 20, 100, 36, true));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseSCV.shouldYieldCCForFirstComsat(true, true, true, false, 12, 100, 36, true));

        // Killed-building zone cooldown stops rebuilding Turrets/Science Facilities on active death spots
        BuildingMap.resetStaticState();
        TilePosition deadTurret = new TilePosition(108, 85);
        BuildingMap.markKilledBuildingZone(deadTurret, UnitType.Terran_Missile_Turret, 10000, 24 * 25);
        assertTrue(BuildingMap.isNearKilledBuildingZone(new TilePosition(107, 86), UnitType.Terran_Missile_Turret, 10200, 4.5));
        assertFalse(BuildingMap.isNearKilledBuildingZone(new TilePosition(107, 86), UnitType.Terran_Supply_Depot, 10200, 4.5));
        assertFalse(BuildingMap.isNearKilledBuildingZone(new TilePosition(120, 120), UnitType.Terran_Missile_Turret, 10200, 4.5));
        assertFalse(BuildingMap.isNearKilledBuildingZone(new TilePosition(107, 86), UnitType.Terran_Missile_Turret, 10000 + 24 * 25, 4.5));

        // 14CC delays Barracks only while safe on 1 CC before 03:00; never deadlocks under attack/rush/timeout
        assertTrue(ChooseBarracks.shouldDelayBarracksFor14CC("14CC", 1, false, false, 24 * 120));
        assertFalse(ChooseBarracks.shouldDelayBarracksFor14CC("14CC", 2, false, false, 24 * 120));
        assertFalse(ChooseBarracks.shouldDelayBarracksFor14CC("14CC", 1, true, false, 24 * 120));
        assertFalse(ChooseBarracks.shouldDelayBarracksFor14CC("14CC", 1, false, true, 24 * 120));
        assertFalse(ChooseBarracks.shouldDelayBarracksFor14CC("14CC", 1, false, false, 24 * 60 * 3));
        assertFalse(ChooseBarracks.shouldDelayBarracksFor14CC("FullBio", 1, false, false, 24 * 120));

        // FullMech/MechGreedyFE Academy timing: immediate vs cloak, otherwise wait for 2 CC + 3 Fac (or 08:00 + 2 Fac)
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseAcademy.shouldBuildMechAcademy(1, 1, 24 * 240, true));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseAcademy.shouldBuildMechAcademy(1, 2, 24 * 360, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseAcademy.shouldBuildMechAcademy(2, 2, 24 * 360, false));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseAcademy.shouldBuildMechAcademy(2, 3, 24 * 360, false));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseAcademy.shouldBuildMechAcademy(1, 2, 24 * 60 * 8, false));

        // BioMech skips Infantry upgrades when Bio count < 6 or Vehicle Weapons is lagging behind with Armory up
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseWeaponInfUp.shouldUpgradeInfantry("FullBio", 2, 0, 0, 0, false));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseWeaponInfUp.shouldUpgradeInfantry("BioMech", 3, 8, 0, 0, true));
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseWeaponInfUp.shouldUpgradeInfantry("BioMech", 8, 4, 0, 0, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseWeaponInfUp.shouldUpgradeInfantry("BioMechFE", 10, 6, 1, 0, true));
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseWeaponInfUp.shouldUpgradeInfantry("BioMechFE", 10, 6, 1, 1, true));

        // Heartbreak Ridge main choke regression: never wall off main choke around Bunker (113,41)
        java.util.List<int[]> chokes = Collections.singletonList(new int[]{114, 41});
        java.util.List<int[]> chokeBunkers = Collections.singletonList(new int[]{113, 41});
        assertTrue(ChoosePosition.isTurretBlockingChokeOrBunker(112, 39, chokes, chokeBunkers),
                "Turret (112,39) touching NW corner of choke Bunker (113,41) must be blocked");
        assertTrue(ChoosePosition.isTurretBlockingChokeOrBunker(111, 42, chokes, chokeBunkers),
                "Turret (111,42) touching SW edge of choke Bunker (113,41) must be blocked");
        assertTrue(ChoosePosition.isTurretBlockingChokeOrBunker(113, 40, chokes, Collections.emptyList()),
                "Turret inside <3.2 tiles of choke center must be blocked");
        assertFalse(ChoosePosition.isTurretBlockingChokeOrBunker(117, 45, chokes, chokeBunkers),
                "Turret safely behind the choke with >=2-tile clearance must be allowed");

        // Beside a Bunker the Turret leaves the way to the base free
        java.util.List<TilePosition> way = java.util.Arrays.asList(new TilePosition(20, 10), new TilePosition(20, 11));
        assertTrue(ChoosePosition.isOnTheWay(18, 10, way));
        assertFalse(ChoosePosition.isOnTheWay(17, 10, way));

        TilePosition pulled = ChoosePosition.pullAnchorTowardBase(new TilePosition(114, 41), new TilePosition(117, 56), 3.0);
        assertTrue(pulled.getY() > 41, "Pulled choke anchor should shift back toward main base");
    }

    @Test
    void proxyEightRaxSupplyAndFourPlayerScoutingVisibility_preventBlockAndMissedEnemy() {
        // ProxyEightRax delays supply only until the proxy Barracks is queued/placed or supply hits 9/10 (18)
        assertTrue(ChooseSupply.shouldDelaySupplyForProxyEightRax(0, 0, 16));
        assertFalse(ChooseSupply.shouldDelaySupplyForProxyEightRax(0, 1, 16));
        assertFalse(ChooseSupply.shouldDelaySupplyForProxyEightRax(1, 0, 16));
        assertFalse(ChooseSupply.shouldDelaySupplyForProxyEightRax(0, 0, 18));

        // CheckMineralWalk command cooldown enforces 12-frame spacing against both unit and tracked frame
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.canIssueMineralWalkCommand(100, 92, 80));
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.canIssueMineralWalkCommand(100, 80, 92));
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.canIssueMineralWalkCommand(100, 88, 88));

        // CheckVisibleBase effective scouting and last-base retention
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.isStartBaseEffectivelyScouted(true, 320.0, 0));
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.isStartBaseEffectivelyScouted(false, 200.0, 1));
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.isStartBaseEffectivelyScouted(false, 240.0, 1));
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.isStartBaseEffectivelyScouted(false, 200.0, 0));

        // Do not remove the last remaining start base if no enemy buildings were spotted yet and scout is >280px away
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.shouldRemoveScoutStartLocation(true, 320.0, 0, 1));
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.shouldRemoveScoutStartLocation(true, 280.0, 0, 1));
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.shouldRemoveScoutStartLocation(true, 320.0, 0, 2));
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckVisibleBase.shouldRemoveScoutStartLocation(false, 200.0, 1, 1));
    }
}
