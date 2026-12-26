package ecgberht;

import ecgberht.BehaviourTrees.Build.Build;
import ecgberht.BehaviourTrees.Build.ChooseArmory;
import ecgberht.BehaviourTrees.Build.ChooseBay;
import ecgberht.BehaviourTrees.Build.ChooseTurret;
import ecgberht.BehaviourTrees.Training.ChooseFireBat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import bwapi.Order;
import bwapi.Race;
import bwapi.TechType;
import bwapi.TilePosition;
import bwapi.UnitType;
import bwapi.UpgradeType;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class BasilFixesTest {

    @AfterEach
    void cleanup() {
        BuildingMap.resetStaticState();
    }

    @Test
    void longWalkToAProxyDoesNotCountAsTimeStuckAtTheSite() {
        Map<Integer, Integer> firstAttempts = new HashMap<>();
        int arrival = 24 * 76;
        assertFalse(Build.shouldAbortBuild(1, Build.framesAtSite(firstAttempts, 7, arrival), 126.0, false));
        assertTrue(Build.shouldAbortBuild(1, Build.framesAtSite(firstAttempts, 7, arrival + 24 * 25), 126.0, false));
    }

    @Test
    void buildAbortAndTileBlacklist_stopInfiniteRetryLoopsAndExpireCleanly() {
        assertFalse(Build.shouldAbortBuild(1, 24, 64.0, false));
        assertFalse(Build.shouldAbortBuild(3, 120, 64.0, false));
        // 4 attempts always aborts even when BWAPI build() returned true
        assertTrue(Build.shouldAbortBuild(4, 120, 64.0, false));
        // Stuck near build site for 25s aborts even with few attempts
        assertTrue(Build.shouldAbortBuild(1, 24 * 25, 120.0, false));
        // Unreachable for 60s aborts regardless of distance
        assertTrue(Build.shouldAbortBuild(0, 24 * 60, 800.0, false));

        TilePosition badTile = new TilePosition(104, 121);
        BuildingMap.blacklistPlacement(badTile, UnitType.Terran_Supply_Depot, 5000);
        assertTrue(BuildingMap.isPlacementBlacklisted(badTile, UnitType.Terran_Supply_Depot, 4999));
        // Different building type at same tile is tracked independently
        assertFalse(BuildingMap.isPlacementBlacklisted(badTile, UnitType.Terran_Factory, 4999));
        // Expires cleanly at/after untilFrame
        assertFalse(BuildingMap.isPlacementBlacklisted(badTile, UnitType.Terran_Supply_Depot, 5000));

        // Pre-nudge only runs once on retry BEFORE build() (never on the same frame as build())
        assertFalse(Build.shouldPreNudgeBeforeRetry(0, false, 64.0, false));
        assertFalse(Build.shouldPreNudgeBeforeRetry(1, false, 64.0, false));
        assertTrue(Build.shouldPreNudgeBeforeRetry(2, false, 64.0, false));
        assertFalse(Build.shouldPreNudgeBeforeRetry(2, true, 64.0, false));
        assertFalse(Build.shouldPreNudgeBeforeRetry(2, false, 200.0, false));
        assertFalse(Build.shouldPreNudgeBeforeRetry(2, false, 64.0, true));

        // Latency-safe cancelConstruction deduplication (stops 3-frame consecutive Cancel Build spam)
        assertTrue(GameState.shouldIssueCancelConstruction(false, true, 25, 19345, -1000, 0));
        assertFalse(GameState.shouldIssueCancelConstruction(false, true, 25, 19346, 19345, 0),
                "Must not resend cancelConstruction on next frame while BWAPI latency hides lastCommandFrame");
        assertFalse(GameState.shouldIssueCancelConstruction(false, true, 25, 19347, 19345, 0));
        assertTrue(GameState.shouldIssueCancelConstruction(false, true, 25, 19357, 19345, 19347));
        assertFalse(GameState.shouldIssueCancelConstruction(true, true, 25, 19400, -1000, 0));
        assertFalse(GameState.shouldIssueCancelConstruction(false, true, 40, 19400, -1000, 0));
    }

    @Test
    void proxyTransition_exitsEarlyWhenHeldOrPastFiveMinutes() {
        // Early game (2:30): stay in proxy even if opponent has bunkers/sunkens
        assertFalse(StrategyManager.shouldExitProxyEarly(24 * 150, 2, false));
        // 3:30 with 2+ Sunkens/Cannons -> exit proxy immediately
        assertTrue(StrategyManager.shouldExitProxyEarly(24 * 210, 2, false));
        // 3:30 with Lair/Spire/Robotics -> exit proxy immediately
        assertTrue(StrategyManager.shouldExitProxyEarly(24 * 210, 0, true));
        // 3:30 with no static defense and no tier 2 -> continue pressure
        assertFalse(StrategyManager.shouldExitProxyEarly(24 * 210, 1, false));
        // 5:00 hard cap -> always exit proxy
        assertTrue(StrategyManager.shouldExitProxyEarly(24 * 300, 0, false));

        // Pressure-aware overload: keep pushing a winning cheese past 03:30 and 05:00!
        assertFalse(StrategyManager.shouldExitProxyEarly(24 * 240, 1, true, true, 7, 3),
                "Active winning push against 1 Sunken + outnumbered enemy must NOT exit at 04:00");
        assertFalse(StrategyManager.shouldExitProxyEarly(24 * 330, 0, false, true, 8, 2),
                "Active winning push past 05:00 must keep finishing the enemy base");
        assertTrue(StrategyManager.shouldExitProxyEarly(24 * 330, 0, false, false, 3, 4),
                "Stalled/repelled push past 05:00 exits cleanly");
        assertTrue(StrategyManager.shouldExitProxyEarly(24 * 240, 2, false, true, 6, 4),
                "2+ completed static defenses exits proxy cleanly");
        assertTrue(StrategyManager.shouldExitProxyEarly(24 * 60 * 7 + 24 * 30, 0, false, true, 8, 2),
                "07:30 absolute cap prevents infinite 1-base stalemate");
    }

    @Test
    void tvZAntiMuta_proactiveBayTurretsAndFirebatSkipWorkTogether() {
        // Non-proxy TvZ starts Bay proactively on Lair (once Refinery + Academy/Factory or 03:30), Academy@3:30, or 4:00
        assertFalse(ChooseBay.needsProactiveTvZBay(Race.Zerg, true, 24 * 300, true, true));
        assertFalse(ChooseBay.needsProactiveTvZBay(Race.Protoss, false, 24 * 300, true, true));
        assertFalse(ChooseBay.needsProactiveTvZBay(Race.Zerg, false, 24 * 180, false, false, false, true),
                "Early Lair before Refinery/Academy should not starve core tech");
        assertTrue(ChooseBay.needsProactiveTvZBay(Race.Zerg, false, 24 * 180, true, false, true, true));
        assertTrue(ChooseBay.needsProactiveTvZBay(Race.Zerg, false, 24 * 210, false, true));
        assertTrue(ChooseBay.needsProactiveTvZBay(Race.Zerg, false, 24 * 210, true, false));
        assertTrue(ChooseBay.needsProactiveTvZBay(Race.Zerg, false, 24 * 240, false, false));

        // Confirmed air (Spire/Mutas/Carriers) demands 3 turrets/base; ground-cloak (Lurker/DT) demands 1/base
        assertEquals(3, ChooseTurret.computeRequiredTurrets(1, true, true, false));
        assertEquals(6, ChooseTurret.computeRequiredTurrets(2, true, true, false));
        assertEquals(2, ChooseTurret.computeRequiredTurrets(2, true, false, false));
        assertEquals(1, ChooseTurret.computeRequiredTurrets(2, false, false, true));
        assertEquals(0, ChooseTurret.computeRequiredTurrets(2, false, false, false));

        // Skip Firebats when Zerg goes Mutas with few Zerglings
        assertTrue(ChooseFireBat.shouldSkipFirebatsAgainstAir(true, 2));
        assertFalse(ChooseFireBat.shouldSkipFirebatsAgainstAir(true, 12));
        assertFalse(ChooseFireBat.shouldSkipFirebatsAgainstAir(false, 2));
    }

    @Test
    void urgentArmory_triggersAgainstAirWithOneFactory() {
        assertTrue(ChooseArmory.needsUrgentAirArmory(true, 1, 0));
        assertFalse(ChooseArmory.needsUrgentAirArmory(true, 0, 0));
        assertFalse(ChooseArmory.needsUrgentAirArmory(true, 2, 1));
        assertFalse(ChooseArmory.needsUrgentAirArmory(false, 2, 0));
        // BioMech transitioning vs Lurkers must not let urgent Armory starve 1st Tank / Siege Mode
        assertFalse(ChooseArmory.needsUrgentAirArmory(true, 1, 0, true));
        assertTrue(ChooseArmory.needsUrgentAirArmory(true, 1, 0, false));

        // vespeneManager hysteresis & cooldown (stops Venator 91x Return Cargo loop and BioMech gas starvation)
        assertEquals(3, GameState.computeTargetGasWorkers(250, 50, 1, 3, false, 24 * 10),
                "Mech/BioMech must NOT evict gas workers at 250 gas");
        assertEquals(2, GameState.computeTargetGasWorkers(460, 300, 1, 3, false, 24 * 10));
        assertEquals(2, GameState.computeTargetGasWorkers(350, 300, 1, 2, false, 24 * 10),
                "Hysteresis band 200..450 keeps workerGas steady");
        assertEquals(3, GameState.computeTargetGasWorkers(180, 300, 1, 2, false, 24 * 10));
        assertEquals(2, GameState.computeTargetGasWorkers(100, 300, 1, 2, false, 24 * 3),
                "Cooldown prevents rapid Return Cargo thrashing");
        assertEquals(1, GameState.computeTargetGasWorkers(320, 300, 1, 3, true, 24 * 10));
        assertEquals(2, GameState.computeTargetGasWorkers(120, 300, 1, 1, true, 24 * 10));

        // Mineral-starved with banked gas: down to 1 worker per refinery
        assertEquals(1, GameState.computeTargetGasWorkers(320, 50, 1, 3, false, 24 * 10));
        assertEquals(3, GameState.computeTargetGasWorkers(320, 50, 2, 3, false, 24 * 10),
                "320 gas is a normal bank with 2 refineries");
    }

    @Test
    void rushKeepsOneGasWorkerOnceTheFirstHundredGasIsBanked() {
        assertEquals(1, GameState.computeTargetGasWorkers(100, 150, 1, 3, false, 24 * 10, true));
        assertEquals(3, GameState.computeTargetGasWorkers(80, 50, 1, 3, false, 24 * 10, true));
        assertEquals(3, GameState.computeTargetGasWorkers(100, 50, 1, 3, false, 24 * 10, false));
    }

    @Test
    void dyingAddonsAreCancelledWithMoreHitPointsThanBuildings() {
        assertTrue(GameState.shouldIssueCancelConstruction(false, true, 90, GameState.ADDON_CANCEL_HP, 1000, -1000, 0));
        assertFalse(GameState.shouldIssueCancelConstruction(false, false, 90, GameState.ADDON_CANCEL_HP, 1000, -1000, 0));
        assertFalse(GameState.shouldIssueCancelConstruction(true, true, 90, GameState.ADDON_CANCEL_HP, 1000, -1000, 0));
        assertFalse(GameState.shouldIssueCancelConstruction(false, true, 90, 1000, -1000, 0));
    }

    @Test
    void islandCheckDropped_releasesOnDeadShipOrIdleAbortAndProceedsOnceOnIsland() {
        // SCV unloaded on island -> immediately ready to build even before ship transitions to RETREAT
        assertEquals(
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.DropCheckOutcome.READY_TO_BUILD,
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.evaluateDropState(true, true, false, true, "DROP"));
        assertEquals(
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.DropCheckOutcome.READY_TO_BUILD,
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.evaluateDropState(true, true, false, false, "DEAD"));

        // Dropship dies while carrying/approaching -> must abort & release islandExpand instead of deadlocking!
        assertEquals(
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.DropCheckOutcome.ABORT_AND_RELEASE,
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.evaluateDropState(true, false, false, false, "DEAD"));

        // Dropship pickup timed out back to IDLE -> abort & release SCV
        assertEquals(
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.DropCheckOutcome.ABORT_AND_RELEASE,
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.evaluateDropState(true, false, false, true, "IDLE"));

        // Dropship aborted back to RETREAT and unloaded SCV at home -> abort & release
        assertEquals(
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.DropCheckOutcome.ABORT_AND_RELEASE,
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.evaluateDropState(true, false, false, true, "RETREAT"));

        // In flight -> WAIT
        assertEquals(
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.DropCheckOutcome.WAIT,
                ecgberht.BehaviourTrees.IslandExpansion.CheckDropped.evaluateDropState(true, false, true, true, "MOVING"));
    }

    @Test
    void workerOscillationAndRepairHysteresis_preventHarvestMoveAndStopLoops() {
        // Latency grace prevents reclaiming freshly-dispatched scout/builder into workerIdle -> CollectMineral
        assertFalse(GameState.shouldReclaimIdleWorker(true, 4, 24),
                "Scout SCV must not be reclaimed during BWAPI latency window");
        assertFalse(GameState.shouldReclaimIdleWorker(true, 15, 20),
                "Builder SCV still showing isGatheringMinerals during latency must not be evicted");
        assertTrue(GameState.shouldReclaimIdleWorker(true, 24, 24));
        assertFalse(GameState.shouldReclaimIdleWorker(false, 100, 20));

        // Low-mineral repair hysteresis prevents 6-frame Move->Stop->Harvest1 loops across SCVs
        assertFalse(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseRepairerForLowMinerals(0, false, 12),
                "Brief mineral dip right after assigning repair must not immediately kick SCV off repair");
        assertTrue(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseRepairerForLowMinerals(0, false, 40));
        assertFalse(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseRepairerForLowMinerals(0, true, 100),
                "Bunker repairers must never be released due to low minerals");
        assertFalse(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseRepairerForLowMinerals(5, false, 100));

        // Departing mobile unit immediately releases repair SCV so it doesn't chase Vultures/Wraiths/Tanks
        assertTrue(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseDepartingMobileTarget(
                true, true, false, true, 4.5, 64.0));
        assertTrue(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseDepartingMobileTarget(
                true, false, true, false, 2.0, 48.0));
        assertTrue(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseDepartingMobileTarget(
                true, false, false, true, 3.0, 80.0));
        assertFalse(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseDepartingMobileTarget(
                true, false, false, false, 0.0, 32.0),
                "Stationary retreating/idle mobile unit keeps its repair SCV");
        assertFalse(ecgberht.BehaviourTrees.Repair.CheckBuildingFlames.shouldReleaseDepartingMobileTarget(
                false, true, true, true, 4.5, 120.0),
                "Buildings are never treated as departing mobile units");
    }

    @Test
    void bunkerUnloadBackoffAndContestedZoneBackoff_stopSpamLoops() {
        // Bunker unload hysteresis: hold >=120f after garrison, then back off 48 -> 120 -> 240f if blocked
        assertFalse(SquadManager.shouldUnloadBunker(0, false, 200, 200, 0));
        assertFalse(SquadManager.shouldUnloadBunker(4, true, 200, 200, 0));
        assertFalse(SquadManager.shouldUnloadBunker(4, false, 72, 200, 0),
                "Must wait BUNKER_MIN_GARRISON_HOLD_FRAMES (120f) before unloading");
        assertTrue(SquadManager.shouldUnloadBunker(4, false, 120, 48, 0));

        // Mineral-locking gives clearance Move orders 36f grace so Build.java doesn't fight gather()
        assertTrue(GameState.shouldDelayMineralLockForMove(Order.Move, 10));
        assertFalse(GameState.shouldDelayMineralLockForMove(Order.Move, 36));
        assertFalse(GameState.shouldDelayMineralLockForMove(Order.MoveToMinerals, 10));
        assertFalse(SquadManager.shouldUnloadBunker(4, false, 200, 80, 1),
                "1 failed unload backs off to 120f");
        assertTrue(SquadManager.shouldUnloadBunker(4, false, 200, 120, 1));
        assertFalse(SquadManager.shouldUnloadBunker(4, false, 500, 180, 2),
                "2+ failed unloads back off to 240f");
        assertTrue(SquadManager.shouldUnloadBunker(4, false, 500, 240, 2));

        // Contested zone exponential backoff stops 36x Turret cancel-rebuild loops
        BuildingMap.resetStaticState();
        TilePosition spot = new TilePosition(70, 122);
        BuildingMap.markKilledBuildingZone(spot, UnitType.Terran_Missile_Turret, 1000, 24 * 25);
        assertFalse(BuildingMap.isNearKilledBuildingZone(spot, UnitType.Terran_Missile_Turret, 1000 + 24 * 25, 4.5));
        // 2nd loss in same 4x4 sector -> 3x duration (75s)
        BuildingMap.markKilledBuildingZone(new TilePosition(71, 121), UnitType.Terran_Missile_Turret, 2000, 24 * 25);
        assertTrue(BuildingMap.isNearKilledBuildingZone(spot, UnitType.Terran_Missile_Turret, 2000 + 24 * 50, 4.5));
        // 3rd loss in same sector -> 10x duration (250s)
        BuildingMap.markKilledBuildingZone(spot, UnitType.Terran_Missile_Turret, 4000, 24 * 25);
        assertTrue(BuildingMap.isNearKilledBuildingZone(spot, UnitType.Terran_Missile_Turret, 4000 + 24 * 200, 4.5));
    }

    @Test
    void supplyReservationAddonThrottleAndTvTSiegePriority_workCleanly() {
        // Reserve 100m at 8/10 (16/20) and 15/18 (30/36) when 0 depots in progress so 10/10 & 18/18 blocks disappear
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseSupply.shouldReserveMineralsForDepot(14, 20, 0, 1, 0, 0, 0, 60, false, false));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseSupply.shouldReserveMineralsForDepot(16, 20, 0, 1, 0, 0, 0, 60, false, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseSupply.shouldReserveMineralsForDepot(16, 20, 1, 1, 0, 0, 0, 60, false, false));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseSupply.shouldReserveMineralsForDepot(30, 36, 0, 1, 1, 0, 0, 75, false, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseSupply.shouldReserveMineralsForDepot(16, 20, 0, 1, 0, 0, 0, 100, false, false));

        // Addon build cooldown stops 13x consecutive ComSat addon spam
        assertTrue(ecgberht.BehaviourTrees.AddonBuild.BuildAddon.shouldIssueAddonBuild(false, false, 5000, -1000, 4900));
        assertFalse(ecgberht.BehaviourTrees.AddonBuild.BuildAddon.shouldIssueAddonBuild(false, false, 5024, 5000, 5000));
        assertTrue(ecgberht.BehaviourTrees.AddonBuild.BuildAddon.shouldIssueAddonBuild(false, false, 5048, 5000, 5000));
        assertFalse(ecgberht.BehaviourTrees.AddonBuild.BuildAddon.shouldIssueAddonBuild(true, false, 6000, -1000, 0));

        // TvT FullMech researches Siege Mode before Spider Mines on 1 Machine Shop
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseVultureMines.shouldDelayMinesForSiegeMode(Race.Terran, true, false, false, 1));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseVultureMines.shouldDelayMinesForSiegeMode(Race.Terran, true, false, true, 1));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseVultureMines.shouldDelayMinesForSiegeMode(Race.Terran, true, false, false, 2));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseVultureMines.shouldDelayMinesForSiegeMode(Race.Protoss, true, false, false, 1));
    }

    @Test
    void tvPZealotRushPivotAndProxyEarlyScouting_avoidPureBioAndBlindProxy() {
        // TvP 2-Gate ZealotRush must pivot to BioMech (not pure FullBio with 0 Tanks/Vultures!)
        assertEquals("BioMech", IntelligenceAgency.chooseAntiZealotRushStrategyName("FullMech"));
        assertEquals("BioMech", IntelligenceAgency.chooseAntiZealotRushStrategyName("14CC"));
        assertEquals("BioMech", IntelligenceAgency.chooseAntiZealotRushStrategyName("BioMechGreedyFE"));
        assertNull(IntelligenceAgency.chooseAntiZealotRushStrategyName("BioMech"));

        // ProxyEightRax on 4-player maps scouts at 5 SCVs so it actually finds the enemy
        assertTrue(ecgberht.BehaviourTrees.Scouting.CheckScout.shouldLaunchScvScout(4, 5, 0, false, false, true, true));
        assertFalse(ecgberht.BehaviourTrees.Scouting.CheckScout.shouldLaunchScvScout(4, 5, 0, false, false, true, false));
    }

    @Test
    void twoPortWraith_includesControlTowerAndCloakAndCapsAtOneTowerEarly() {
        ecgberht.Strategies.TwoPortWraith tpw = new ecgberht.Strategies.TwoPortWraith();
        assertTrue(tpw.buildAddons.contains(UnitType.Terran_Control_Tower),
                "TwoPortWraith must include Control Tower in buildAddons");
        assertTrue(tpw.techToResearch.contains(TechType.Cloaking_Field),
                "TwoPortWraith must include Cloaking Field in techToResearch");
        assertTrue(ecgberht.BehaviourTrees.AddonBuild.ChooseTower.shouldBuildAnotherControlTower("TwoPortWraith", 0, false));
        assertFalse(ecgberht.BehaviourTrees.AddonBuild.ChooseTower.shouldBuildAnotherControlTower("TwoPortWraith", 1, false),
                "TwoPortWraith should not stall 2nd Starport building a 2nd Control Tower");
        assertTrue(ecgberht.BehaviourTrees.AddonBuild.ChooseTower.shouldBuildAnotherControlTower("TwoPortWraith", 1, true));
        assertTrue(ecgberht.BehaviourTrees.AddonBuild.ChooseTower.shouldBuildAnotherControlTower("FullMech", 1, false));
    }

    @Test
    void bioMechVsLurkers_neverDeadlocksAtZeroTanksAndResearchesSiegeBeforeMines() {
        // 1st Tank must NEVER be blocked to save gas for Siege Mode (avoids deadlock with shouldDelaySiegeModeForFirstUnits)
        assertFalse(ecgberht.Modules.MacroManager.shouldBlockTankForCriticalTech(false, true, 0, false));
        assertFalse(ecgberht.Modules.MacroManager.shouldBlockTankForCriticalTech(true, true, 0, true),
                "Against Lurkers, Tank #1 takes priority over Stim too");
        assertFalse(ecgberht.Modules.MacroManager.shouldBlockTankForCriticalTech(false, true, 1, true),
                "Against Lurkers, Tank #2 is not blocked by Siege saving");
        assertTrue(ecgberht.Modules.MacroManager.shouldBlockTankForCriticalTech(false, true, 2, true));

        // Barracks yields minerals for Tank #1 against Lurkers even under defense with <4 Marines
        assertTrue(ecgberht.Modules.MacroManager.shouldYieldBioForTank(
                true, true, false, true, 100, 120, 1, true, 0, true));
        assertTrue(ecgberht.Modules.MacroManager.shouldYieldBioForTank(
                true, true, false, true, 100, 120, 2, true, 1, true));
        assertFalse(ecgberht.Modules.MacroManager.shouldYieldBioForTank(
                true, true, false, true, 100, 120, 2, true, 2, false));

        // Barracks also yields minerals when Machine Shop has >=150g ready for Siege Mode
        assertTrue(ecgberht.Modules.MacroManager.shouldYieldBioForSiegeMode(
                true, false, false, true, 100, 160, 1, 3, true));
        assertFalse(ecgberht.Modules.MacroManager.shouldYieldBioForSiegeMode(
                true, false, false, true, 100, 160, 0, 3, true),
                "With 0 Tanks under defense, train Tank #1 before yielding for Siege Mode");

        // TvZ vs Lurkers must research Siege Mode before Spider Mines on 1 Machine Shop
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseVultureMines.shouldDelayMinesForSiegeMode(
                Race.Zerg, true, false, false, 1, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseVultureMines.shouldDelayMinesForSiegeMode(
                Race.Zerg, true, false, false, 1, false));
    }

    @Test
    void fullMechAnd14CC_avoidExtraBarracksAndUnlockArmoryAndVultureTech() {
        ecgberht.Strategies.FastCC fastCC = new ecgberht.Strategies.FastCC();
        assertEquals(1, fastCC.raxPerCC, "14CC should stay on 1 Barracks before transitioning");

        ecgberht.Strategies.FullMech fm = new ecgberht.Strategies.FullMech();
        assertTrue(fm.techToResearch.contains(TechType.Spider_Mines));
        assertTrue(fm.upgradesToResearch.contains(UpgradeType.Ion_Thrusters));

        // FullMech starts Armory once Siege Mode is researching (doesn't wait for completion)
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseArmory.canStartStandardArmory(
                "FullMech", 2, 2, false, true, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseArmory.canStartStandardArmory(
                "FullMech", 2, 2, false, false, false));
        assertFalse(ecgberht.BehaviourTrees.Build.ChooseArmory.canStartStandardArmory(
                "BioMech", 2, 2, false, true, false));
        assertTrue(ecgberht.BehaviourTrees.Build.ChooseArmory.canStartStandardArmory(
                "BioMech", 2, 2, true, false, false));
    }

    @Test
    void attackedBase_doesNotPutEverySquadInDefense() {
        assertTrue(ecgberht.Util.SquadMovement.leavesFlyersToOthers(5, 0, 12), "Tanks and Vultures cannot hit them");
        assertTrue(ecgberht.Util.SquadMovement.leavesFlyersToOthers(2, 3, 30), "2 flyers do not stop a big army");
        assertFalse(ecgberht.Util.SquadMovement.leavesFlyersToOthers(5, 3, 30));
        assertFalse(ecgberht.Util.SquadMovement.leavesFlyersToOthers(1, 4, 6), "Marines and Goliaths defend");
        assertEquals(Squad.Status.ATTACK, Squad.inheritedStatus(Squad.Status.ATTACK, true, 100));
        assertEquals(Squad.Status.REGROUP, Squad.inheritedStatus(Squad.Status.REGROUP, true, 100));
        assertEquals(Squad.Status.DEFENSE, Squad.inheritedStatus(Squad.Status.DEFENSE, true, 100));
        assertEquals(Squad.Status.DEFENSE, Squad.inheritedStatus(Squad.Status.DEFENSE, false, 12));
        assertEquals(Squad.Status.IDLE, Squad.inheritedStatus(Squad.Status.DEFENSE, false, 36));
    }

    @Test
    void squadStatusHysteresis_preventsShortIdleAttackAndDefenseFlapping() {
        // ATTACK -> IDLE and ATTACK -> ADVANCE are held for ATTACK_MIN_HOLD_FRAMES
        assertEquals(Squad.Status.ATTACK,
                ecgberht.Util.SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.IDLE, 3, false));
        assertEquals(Squad.Status.ATTACK,
                ecgberht.Util.SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.ADVANCE, 2, false));
        assertEquals(Squad.Status.ADVANCE,
                ecgberht.Util.SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.ADVANCE, 24, false));
        assertEquals(Squad.Status.IDLE,
                ecgberht.Util.SquadMovement.resolveStatusWithHysteresis(Squad.Status.ATTACK, Squad.Status.IDLE, 24, false));

        // DEFENSE -> IDLE is held for DEFENSE_MIN_HOLD_FRAMES, while entering DEFENSE is immediate
        assertEquals(Squad.Status.DEFENSE,
                ecgberht.Util.SquadMovement.resolveStatusWithHysteresis(Squad.Status.DEFENSE, Squad.Status.IDLE, 12, false));
        assertEquals(Squad.Status.IDLE,
                ecgberht.Util.SquadMovement.resolveStatusWithHysteresis(Squad.Status.DEFENSE, Squad.Status.IDLE, 36, false));
        assertEquals(Squad.Status.DEFENSE,
                ecgberht.Util.SquadMovement.resolveStatusWithHysteresis(Squad.Status.IDLE, Squad.Status.DEFENSE, 1, false));

        // updateAttack() does not reset an ATTACK squad fighting enemies near our choke
        assertFalse(GameState.shouldResetAttackingSquadToIdle(Squad.Status.ATTACK, false, false, false, true, 100));
        assertFalse(GameState.shouldResetAttackingSquadToIdle(Squad.Status.ATTACK, false, false, false, false, 3));
        assertTrue(GameState.shouldResetAttackingSquadToIdle(Squad.Status.ATTACK, false, false, false, false, 24));
    }

    @Test
    void tvZAcademyBeforeBayAndMedicCap_preventEarlyBayDelayAndMedicBloat() {
        // TvZ bio/biomech starts Academy before proactive E-Bay even if raw Lair is seen early (< 04:20)
        assertTrue(ChooseBay.shouldDeferBayForAcademyInTvZ(Race.Zerg, true, false, false, 24 * 210));
        // Once Academy is started, or Spire/Mutas/Lurkers confirmed, or past 04:20 -> build Bay immediately
        assertFalse(ChooseBay.shouldDeferBayForAcademyInTvZ(Race.Zerg, true, true, false, 24 * 210));
        assertFalse(ChooseBay.shouldDeferBayForAcademyInTvZ(Race.Zerg, true, false, true, 24 * 210));
        assertFalse(ChooseBay.shouldDeferBayForAcademyInTvZ(Race.Zerg, true, false, false, 24 * 265));
        assertFalse(ChooseBay.shouldDeferBayForAcademyInTvZ(Race.Zerg, false, false, false, 24 * 210));

        // Medic cap: respects 1:4 ratio and hard-caps at 14 alive Medics
        assertTrue(ecgberht.BehaviourTrees.Training.ChooseMedic.canTrainMoreMedics(2, 16, 4));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseMedic.canTrainMoreMedics(3, 16, 4));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseMedic.canTrainMoreMedics(14, 80, 0),
                "Alive Medics must be hard-capped at 14 to prevent gas starvation");

        // Wraiths yield Starport/gas to the first Science Vessel vs Lurkers/Hive/Defilers/DTs
        assertTrue(ecgberht.BehaviourTrees.Training.ChooseWraith.shouldYieldStarportForUrgentVessel(
                "BioMechFE", false, true, 0, true));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseWraith.shouldYieldStarportForUrgentVessel(
                "BioMechFE", false, true, 1, true),
                "Once 1st Science Vessel exists, Wraiths are allowed again");
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseWraith.shouldYieldStarportForUrgentVessel(
                "TwoPortWraith", false, true, 0, true),
                "Dedicated Wraith openers are not blocked");
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseWraith.shouldYieldStarportForUrgentVessel(
                "BioMechFE", true, true, 0, true),
                "Island maps still allow Wraiths");
    }

    @Test
    void naturalExpansionRetryThrottleMineClearAndVultureOwnNaturalProtection_workCleanly() {
        // Build retry throttle prevents 3 consecutive frames of transient unbuildability from instant-aborting
        assertFalse(Build.canAttemptBuildNow(6311, 6296, 6310),
                "Must respect 24f cooldown since lastAttemptFrame even if lastCommandFrame did not advance");
        assertFalse(Build.canAttemptBuildNow(6311, 6300, 6200),
                "Must respect 24f cooldown since lastCommandFrame");
        assertTrue(Build.canAttemptBuildNow(6334, 6296, 6310));

        // Allied Spider Mine pixel-margin check catches both interior AND border-adjacent mines
        // 4x3 CC at tile (116, 89) -> pixels [3712..3840] x [2848..2944], margin 24px -> [3688..3864] x [2824..2968]
        assertTrue(Build.isMineBlockingFootprint(3712, 2848, 116, 89, 4, 3), "Mine on top-left corner blocks CC");
        assertTrue(Build.isMineBlockingFootprint(3692, 2860, 116, 89, 4, 3), "Mine 20px outside west border blocks CC");
        assertTrue(Build.isMineBlockingFootprint(3860, 2962, 116, 89, 4, 3), "Mine near SE border blocks CC");
        assertFalse(Build.isMineBlockingFootprint(3650, 2860, 116, 89, 4, 3), "Mine 2 tiles away does not block CC");

        // Worker destroys allied Spider Mine first as soon as within 256px, with 8f latency-safe AttackUnit guard
        assertTrue(Build.shouldClearAlliedSpiderMineNow(true, 220.0));
        assertFalse(Build.shouldClearAlliedSpiderMineNow(true, 400.0));
        assertFalse(Build.shouldClearAlliedSpiderMineNow(false, 64.0));
        assertTrue(Build.shouldIssueAttackOnAlliedMine(1020, 1000, false, false, false));
        assertFalse(Build.shouldIssueAttackOnAlliedMine(1003, 1000, false, false, false),
                "Must wait 8f command latency before re-issuing attack on allied mine");
        assertFalse(Build.shouldIssueAttackOnAlliedMine(1020, 1000, false, false, true),
                "Must not reissue attack when already targeting the blocking mine");
        assertFalse(Build.shouldIssueAttackOnAlliedMine(1020, 1000, true, false, false));
        // Fresh arrival / post-mine-clear only waits 6f latency, while retries still enforce 24f cooldown
        assertTrue(Build.canAttemptBuildNow(1010, 1000, 900, 0));
        assertFalse(Build.canAttemptBuildNow(1010, 1000, 900, 1));

        // Natural CC uses short flat cooldown (12s); other CCs/Refineries use 20s; depots use 90s
        assertEquals(Build.NATURAL_CC_BLACKLIST_FRAMES,
                Build.computeBlacklistDuration(UnitType.Terran_Command_Center, true));
        assertEquals(Build.EXPAND_OR_REFINERY_BLACKLIST_FRAMES,
                Build.computeBlacklistDuration(UnitType.Terran_Command_Center, false));
        assertEquals(Build.EXPAND_OR_REFINERY_BLACKLIST_FRAMES,
                Build.computeBlacklistDuration(UnitType.Terran_Refinery, false));
        assertEquals(Build.PLACEMENT_BLACKLIST_FRAMES,
                Build.computeBlacklistDuration(UnitType.Terran_Supply_Depot, false));

        // Vultures never proactively mine our own natural or pending CC, even when BWEM ground dist is MAX_VALUE
        assertTrue(ecgberht.Agents.VultureTactics.shouldSkipMiningOwnExpansion(
                Integer.MAX_VALUE, Integer.MAX_VALUE, true, 900.0, 3200.0));
        assertTrue(ecgberht.Agents.VultureTactics.shouldSkipMiningOwnExpansion(
                Integer.MAX_VALUE, Integer.MAX_VALUE, false, 950.0, 3000.0),
                "Euclidean fallback must protect nearby own-side expansions when wall breaks ground pathing");
        assertFalse(ecgberht.Agents.VultureTactics.shouldSkipMiningOwnExpansion(
                2800, 1200, false, 2600.0, 1100.0),
                "Enemy-side expansions remain valid proactive mine targets");
    }

    @Test
    void scoutingTree_continuesSendingScoutBetweenBasesAndSkipsDuringMineralWalk() {
        // 2-player / final-base deduction sets enemyMainBase before arrival, so SendScout must keep moving
        assertTrue(ecgberht.BehaviourTrees.Scouting.SendScout.shouldKeepScouting(false, 1));
        assertTrue(ecgberht.BehaviourTrees.Scouting.SendScout.shouldKeepScouting(true, 1));
        assertFalse(ecgberht.BehaviourTrees.Scouting.SendScout.shouldKeepScouting(true, 2));
        assertFalse(ecgberht.BehaviourTrees.Scouting.SendScout.shouldKeepScouting(true, 0));
        assertFalse(ecgberht.BehaviourTrees.Scouting.SendScout.shouldKeepScouting(false, 0));

        // CheckMineralWalk pure step transitions
        assertEquals(ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.MineralWalkStep.WALKING,
                ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.evaluateMineralWalkStep(true, 96.0, false, 3));
        assertEquals(ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.MineralWalkStep.DONE,
                ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.evaluateMineralWalkStep(true, 24.0, false, 3));
        assertEquals(ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.MineralWalkStep.DONE,
                ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.evaluateMineralWalkStep(false, 96.0, false, 3));
        assertEquals(ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.MineralWalkStep.TIMED_OUT,
                ecgberht.BehaviourTrees.Scouting.CheckMineralWalk.evaluateMineralWalkStep(true, 96.0, true, 12));

        // Full 2-player scouting tree simulation: CheckVisibleBase sets enemyMainBase while baseVisible=false,
        // yet SendScout must continue advancing waypoints until enemyFound=true or base becomes visible.
        final boolean[] hasScout = {false};
        final boolean[] hasEnemyMainBase = {false};
        final int[] remainingSLs = {1};
        final boolean[] mineralWalking = {false};
        final boolean[] baseVisible = {false};
        final boolean[] enemyFound = {false};
        final int[] sendCount = {0};

        ecgberht.brain.BrainTree tree = Ecgberht.buildScoutingTree(
                new ecgberht.brain.BrainActionLambda("CheckScout", () ->
                        !hasScout[0] ? ecgberht.brain.BrainStatus.SUCCESS : ecgberht.brain.BrainStatus.FAILURE),
                new ecgberht.brain.BrainActionLambda("ChooseScout", () -> {
                    hasScout[0] = true;
                    return ecgberht.brain.BrainStatus.SUCCESS;
                }),
                new ecgberht.brain.BrainActionLambda("SendScout", () -> {
                    if (ecgberht.BehaviourTrees.Scouting.SendScout.shouldKeepScouting(
                            hasEnemyMainBase[0], remainingSLs[0])) {
                        sendCount[0]++;
                        return ecgberht.brain.BrainStatus.SUCCESS;
                    }
                    hasScout[0] = false;
                    return ecgberht.brain.BrainStatus.FAILURE;
                }),
                new ecgberht.brain.BrainActionLambda("CheckMineralWalk", () ->
                        mineralWalking[0] ? ecgberht.brain.BrainStatus.FAILURE : ecgberht.brain.BrainStatus.SUCCESS),
                new ecgberht.brain.BrainActionLambda("CheckVisibleBase", () -> {
                    if (remainingSLs[0] == 1) {
                        hasEnemyMainBase[0] = true;
                    }
                    if (baseVisible[0] && remainingSLs[0] > 0) {
                        remainingSLs[0]--;
                        return ecgberht.brain.BrainStatus.SUCCESS;
                    }
                    return ecgberht.brain.BrainStatus.FAILURE;
                }),
                new ecgberht.brain.BrainActionLambda("CheckEnemyBaseVisible", () -> {
                    if (enemyFound[0]) {
                        hasScout[0] = false;
                        remainingSLs[0] = 0;
                        return ecgberht.brain.BrainStatus.SUCCESS;
                    }
                    return ecgberht.brain.BrainStatus.FAILURE;
                })
        );

        // Tick 1: 2p scout chosen and sent
        tree.getRootNode().evaluate();
        assertTrue(hasScout[0]);
        assertEquals(1, sendCount[0]);

        // Tick 2: CheckVisibleBase deduces enemyMainBase on the 1 remaining SL while still not visible;
        // SendScout must NOT abort the scout and must keep ticking intermediate waypoints
        tree.getRootNode().evaluate();
        assertTrue(hasEnemyMainBase[0]);
        assertTrue(hasScout[0]);
        assertEquals(2, sendCount[0]);

        // Tick 3: active mineral walk returns FAILURE, so SendScout does not cancel rightClick(mineral)
        mineralWalking[0] = true;
        tree.getRootNode().evaluate();
        assertEquals(2, sendCount[0]);

        // Tick 4: mineral walk finishes and enemy building is spotted -> hands off & stops sending
        mineralWalking[0] = false;
        enemyFound[0] = true;
        tree.getRootNode().evaluate();
        assertFalse(hasScout[0]);
        assertEquals(2, sendCount[0]);
    }

    @Test
    void slice4_tvpMinesTurretCapFirebatCapAndProactiveGoliathCharonWraith() {
        // 1. TvP Spider Mines vs Siege Mode priority
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, true, false, false, 1, 0, 2, false, false),
                "2+ Gateways without Assimilator/Cyber prioritizes Spider Mines before Siege Mode");
        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, true, false, false, 1, 0, 1, true, true),
                "Active early pressure in TvP prioritizes Spider Mines");
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, true, false, false, 1, 0, 2, true, false));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, true, false, false, 1, 1, 2, false, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, true, false, false, 2, 0, 2, false, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, true, false, true, 1, 0, 2, false, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, true, true, false, 1, 0, 2, false, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Zerg, true, false, false, 1, 0, 2, false, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseSiegeMode.shouldPreferMinesOverSiegeVsProtoss(
                Race.Protoss, false, false, false, 1, 0, 2, false, true));

        // 2. ChooseTurret defensive spending caps
        assertEquals(0, ChooseTurret.computeRequiredTurrets(2, false, false, true, true, 0, false),
                "Pure ground-only attack with no air/cloak threat builds 0 turrets");
        assertEquals(2, ChooseTurret.computeRequiredTurrets(1, true, true, false, false, 300, false));
        assertEquals(4, ChooseTurret.computeRequiredTurrets(4, true, true, false, false, 300, false),
                "Confirmed air without Starport/Armory caps turrets at 4 even with floating gas");
        assertEquals(12, ChooseTurret.computeRequiredTurrets(4, true, true, false, false, 300, true),
                "Once Starport or Armory is up, standard 3/base scaling applies");
        assertEquals(6, ChooseTurret.computeRequiredTurrets(2, true, true, false, false, 150, false));

        // 3. Firebat caps vs Spire/Mutalisks
        assertTrue(ChooseFireBat.shouldSkipFirebatsAgainstAir(true, 12, 2));
        assertFalse(ChooseFireBat.shouldSkipFirebatsAgainstAir(true, 16, 2));
        assertTrue(ChooseFireBat.shouldSkipFirebatsAgainstAir(true, 30, 4),
                "4+ Mutalisks always skips Firebats regardless of Zergling count");
        assertFalse(ChooseFireBat.shouldSkipFirebatsAgainstAir(false, 2, 0));

        assertEquals(2, IntelligenceAgency.computeDesiredFirebats(24, 16, false, true, 2),
                "Firebats capped at 2 when Spire/Mutalisks are present");
        assertEquals(0, IntelligenceAgency.computeDesiredFirebats(24, 16, false, true, 4),
                "0 Firebats desired once 4+ Mutalisks are out");
        assertEquals(3, IntelligenceAgency.computeDesiredFirebats(24, 16, false, false, 0));

        // 4. Proactive TvP Goliaths, urgent Charon Boosters, and Wraith cap vs mass Wraiths
        assertEquals(3, IntelligenceAgency.computeProactiveProtossGoliaths(true, 24 * 60 * 8, true, 0));
        assertEquals(5, IntelligenceAgency.computeProactiveProtossGoliaths(true, 24 * 60 * 8, true, 5));
        assertEquals(0, IntelligenceAgency.computeProactiveProtossGoliaths(true, 24 * 60 * 7, true, 0));
        assertEquals(0, IntelligenceAgency.computeProactiveProtossGoliaths(false, 24 * 60 * 8, true, 0));
        assertEquals(0, IntelligenceAgency.computeProactiveProtossGoliaths(true, 24 * 60 * 8, false, 0));

        assertTrue(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(
                0, 3, 4, false, false, 100, false, true));
        assertTrue(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(
                2, 3, 2, true, false, 100, false, true));
        assertTrue(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(
                2, 3, 2, false, false, 200, false, true));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(
                2, 3, 2, false, false, 150, false, true));
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(
                3, 6, 4, false, false, 200, false, true),
                "Proactive guard without air threat stops at 3 Goliaths on Machine Shop Factories");
        assertFalse(ecgberht.BehaviourTrees.Training.ChooseGoliath.shouldTrainGoliath(
                0, 3, 4, false, false, 200, true, true),
                "BioMech never triggers proactive non-air Goliaths");

        assertTrue(ecgberht.BehaviourTrees.Upgrade.ChooseCharonBoosters.shouldUrgentCharonBoosters(true, 2, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseCharonBoosters.shouldUrgentCharonBoosters(true, 1, true));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseCharonBoosters.shouldUrgentCharonBoosters(true, 2, false));
        assertFalse(ecgberht.BehaviourTrees.Upgrade.ChooseCharonBoosters.shouldUrgentCharonBoosters(false, 3, true));

        assertEquals(0, ecgberht.BehaviourTrees.Training.ChooseWraith.computeEnemyHeavyAA(0, 0, 0, 0, 0, 5));
        int wraithHeavyAA = ecgberht.BehaviourTrees.Training.ChooseWraith.computeEnemyHeavyAA(0, 0, 0, 0, 0, 6);
        assertEquals(4, wraithHeavyAA);
        assertEquals(2, ecgberht.BehaviourTrees.Training.ChooseWraith.computeEffectiveMaxWraiths(
                10, "FullMech", false, false, 0, wraithHeavyAA));
    }
}
