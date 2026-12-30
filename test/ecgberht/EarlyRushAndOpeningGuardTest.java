package ecgberht;

import ecgberht.BehaviourTrees.Build.ChooseAcademy;
import ecgberht.BehaviourTrees.Build.ChooseBarracks;
import ecgberht.BehaviourTrees.Build.ChooseExpand;
import ecgberht.BehaviourTrees.Build.ChooseBunker;
import ecgberht.BehaviourTrees.Training.ChooseMarine;
import ecgberht.Modules.MacroManager;
import org.junit.jupiter.api.Test;
import bwapi.Race;
import bwapi.TilePosition;
import bwapi.UnitType;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

public class EarlyRushAndOpeningGuardTest {

    @Test
    void classifyUnscoutedZerglingRush_detectsEarlyAndNinePoolWithoutEnemyBase() {
        assertEquals(IntelligenceAgency.EnemyStrats.EarlyPool,
                IntelligenceAgency.classifyUnscoutedZerglingRush(24 * 140, 2, 0));
        assertEquals(IntelligenceAgency.EnemyStrats.EarlyPool,
                IntelligenceAgency.classifyUnscoutedZerglingRush(24 * 170, 2, 2));
        assertEquals(IntelligenceAgency.EnemyStrats.NinePool,
                IntelligenceAgency.classifyUnscoutedZerglingRush(24 * 180, 2, 2));
        assertEquals(IntelligenceAgency.EnemyStrats.NinePool,
                IntelligenceAgency.classifyUnscoutedZerglingRush(24 * 190, 4, 0));
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown,
                IntelligenceAgency.classifyUnscoutedZerglingRush(24 * 200, 1, 1));
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown,
                IntelligenceAgency.classifyUnscoutedZerglingRush(24 * 215, 6, 4));
    }

    @Test
    void isMarineRush_detectsEarlyMarinesAndMarinesWithSCVs() {
        // First Marine at 02:09, or 4 Marines at 02:55
        assertTrue(IntelligenceAgency.isMarineRush(24 * 129, 1, 0, 0, false));
        assertTrue(IntelligenceAgency.isMarineRush(24 * 175, 4, 0, 0, false));
        // Marines that come with SCVs
        assertTrue(IntelligenceAgency.isMarineRush(24 * 200, 2, 1, 2, false));
        // Standard openings show their first Marine from 02:27
        assertFalse(IntelligenceAgency.isMarineRush(24 * 147, 1, 0, 0, false));
        assertFalse(IntelligenceAgency.isMarineRush(24 * 177, 3, 0, 0, false));
        // One scouting SCV
        assertFalse(IntelligenceAgency.isMarineRush(24 * 200, 1, 1, 1, false));
        assertFalse(IntelligenceAgency.isMarineRush(24 * 300, 6, 4, 4, false));
    }

    @Test
    void oneVisitorIsNoAttackUnlessItIsHidden() {
        assertTrue(GameState.isLoneInvader(Collections.singletonList(UnitType.Terran_Vulture)));
        assertTrue(GameState.isLoneInvader(Arrays.asList(UnitType.Zerg_Zergling, UnitType.Zerg_Drone)));
        assertFalse(GameState.isLoneInvader(Arrays.asList(UnitType.Protoss_Zealot, UnitType.Protoss_Zealot)));
        assertFalse(GameState.isLoneInvader(Arrays.asList(UnitType.Terran_Marine, UnitType.Terran_SCV, UnitType.Terran_SCV)));
        assertFalse(GameState.isLoneInvader(Collections.singletonList(UnitType.Protoss_Dark_Templar)));
        assertFalse(GameState.isLoneInvader(Collections.singletonList(UnitType.Protoss_Photon_Cannon)));
    }

    @Test
    void naturalWallIsKeptInARushOnlyWhenItAndItsBunkerFinishFirst() {
        assertTrue(GameState.canFinishNaturalWall(0, 300, 2400.0, 4.0));
        assertFalse(GameState.canFinishNaturalWall(400, 450, 2000.0, 4.0));
        assertFalse(GameState.canFinishNaturalWall(0, 0, 0.0, 4.0));
    }

    @Test
    void earlyMarinesBehindARefineryAreNoRushUnlessTheyComeWithSCVs() {
        assertFalse(IntelligenceAgency.isMarineRush(3142, 1, 0, 0, true));
        assertFalse(IntelligenceAgency.isMarineRush(24 * 175, 3, 0, 0, true));
        assertTrue(IntelligenceAgency.isMarineRush(24 * 200, 2, 1, 2, true));
    }

    @Test
    void bioPushIsSeenByItsBarracksOrByItsArmy() {
        assertTrue(IntelligenceAgency.isBioPush(24 * 140, 2, 0, 0));
        assertFalse(IntelligenceAgency.isBioPush(24 * 220, 2, 0, 0), "Two Barracks are normal later");
        assertTrue(IntelligenceAgency.isBioPush(24 * 300, 0, 0, 6), "The scout may miss the Barracks");
        assertFalse(IntelligenceAgency.isBioPush(24 * 300, 0, 0, 5));
        assertFalse(IntelligenceAgency.isBioPush(24 * 300, 2, 1, 6), "Marines with a Factory");
        assertFalse(IntelligenceAgency.isBioPush(24 * 400, 0, 0, 12));
    }

    @Test
    void mechTrainsMoreMarinesBeforeABioPush() {
        assertEquals(8, ChooseMarine.maxMarinesForMech(false, true, false));
        assertEquals(3, ChooseMarine.maxMarinesForMech(false, false, false));
        assertEquals(4, ChooseMarine.maxMarinesForMech(false, false, true));
        assertEquals(5, ChooseMarine.maxMarinesForMech(true, false, false));
    }

    @Test
    void mainWithoutBarracksAt0220MeansThatTheyAreHidden() {
        assertTrue(IntelligenceAgency.isHidingBarracks(24 * 140, false, false));
        assertFalse(IntelligenceAgency.isHidingBarracks(24 * 139, false, false), "Barracks may still come");
        assertFalse(IntelligenceAgency.isHidingBarracks(24 * 226, false, false), "The scout may be dead");
        assertFalse(IntelligenceAgency.isHidingBarracks(24 * 140, true, false));
        assertFalse(IntelligenceAgency.isHidingBarracks(24 * 140, false, true), "It expands before the Barracks");
    }

    @Test
    void oneDepotAwayFromTheStartPositionsIsAnExpansion() {
        TilePosition main = new TilePosition(117, 117);
        TilePosition natural = new TilePosition(75, 118);
        List<TilePosition> starts = Arrays.asList(new TilePosition(7, 6), main);
        assertTrue(IntelligenceAgency.hasExpanded(Collections.singletonList(natural), starts));
        assertTrue(IntelligenceAgency.hasExpanded(Arrays.asList(main, natural), starts));
        assertFalse(IntelligenceAgency.hasExpanded(Collections.singletonList(main), starts));
        assertFalse(IntelligenceAgency.hasExpanded(Collections.emptyList(), starts));
    }

    @Test
    void nexusBunkerIsWantedFromTheFirstFactoryToTheThirdBase() {
        assertTrue(GameState.wantsNexusBunker(true, 2, 1, 24 * 230));
        assertFalse(GameState.wantsNexusBunker(true, 1, 1, 24 * 230));
        assertFalse(GameState.wantsNexusBunker(true, 2, 0, 24 * 230));
        assertFalse(GameState.wantsNexusBunker(false, 2, 1, 24 * 230));
        assertFalse(GameState.wantsNexusBunker(true, 3, 1, 24 * 230));
        assertFalse(GameState.wantsNexusBunker(true, 2, 1, 24 * 600));
    }

    @Test
    void minersFillTheRefineriesAgainOnceTheFirstBaseIsPlaced() {
        assertEquals(3, GameState.minersBackToGas(3, 1, 0));
        assertEquals(1, GameState.minersBackToGas(3, 1, 2));
        assertEquals(0, GameState.minersBackToGas(3, 1, 3));
        assertEquals(0, GameState.minersBackToGas(1, 1, 2));
        assertEquals(0, GameState.minersBackToGas(3, 0, 0));
    }

    @Test
    void bunkerGoesBeforeTheSecondDepotAndTheAcademyInAMarineRush() {
        assertTrue(ChooseBunker.shouldBuildRushBunkerFirst(true, 1, 1, 0, 24 * 145));
        assertFalse(ChooseBunker.shouldBuildRushBunkerFirst(false, 1, 1, 0, 24 * 145));
        assertFalse(ChooseBunker.shouldBuildRushBunkerFirst(true, 1, 0, 0, 24 * 145));
        assertFalse(ChooseBunker.shouldBuildRushBunkerFirst(true, 1, 1, 1, 24 * 145));
        // From 02:45 the Bunker is not ready in time, so nothing waits for it
        assertFalse(ChooseBunker.shouldBuildRushBunkerFirst(true, 1, 1, 0, 24 * 165));
        assertFalse(ChooseBunker.isTooLateForRushBunker(true, 0, 24 * 164));
        assertTrue(ChooseBunker.isTooLateForRushBunker(true, 0, 24 * 165));
        assertFalse(ChooseBunker.isTooLateForRushBunker(true, 1, 24 * 165));
        assertFalse(ChooseBunker.isTooLateForRushBunker(false, 0, 24 * 165));
        assertFalse(ChooseBunker.isTooLateForRushBunker(true, 0, 24 * 210));
    }

    @Test
    void choosePivotAfterEarlyCCCancel_pivotsGreedyOpeningsOnlyOnOneBaseEarly() {
        assertEquals("FullBio", GameState.choosePivotAfterEarlyCCCancel("14CC", Race.Zerg, 1, 24 * 165));
        assertEquals("FullBio", GameState.choosePivotAfterEarlyCCCancel("BioGreedyFE", Race.Zerg, 1, 24 * 200));
        assertEquals("BioMech", GameState.choosePivotAfterEarlyCCCancel("14CC", Race.Protoss, 1, 24 * 165));
        assertEquals("BioMech", GameState.choosePivotAfterEarlyCCCancel("MechGreedyFE", Race.Terran, 1, 24 * 165));
        assertNull(GameState.choosePivotAfterEarlyCCCancel("FullBio", Race.Zerg, 1, 24 * 165));
        assertNull(GameState.choosePivotAfterEarlyCCCancel("14CC", Race.Zerg, 2, 24 * 165));
        assertNull(GameState.choosePivotAfterEarlyCCCancel("14CC", Race.Zerg, 1, 24 * 60 * 5 + 1));
    }

    @Test
    void chooseBarracksAndExpandGuards_respectRecentCCCancel() {
        assertTrue(ChooseBarracks.shouldDelayBarracksFor14CC("14CC", 1, false, false, 24 * 120, false));
        assertFalse(ChooseBarracks.shouldDelayBarracksFor14CC("14CC", 1, false, false, 24 * 120, true));

        assertTrue(ChooseExpand.canUrgentFastExpand(1, false, false, false, false));
        assertFalse(ChooseExpand.canUrgentFastExpand(1, true, false, false, false));
        assertFalse(ChooseExpand.canUrgentFastExpand(1, false, true, false, false));
        assertFalse(ChooseExpand.canUrgentFastExpand(1, false, false, true, false));
        assertFalse(ChooseExpand.canUrgentFastExpand(1, false, false, false, true));
        assertFalse(ChooseExpand.canUrgentFastExpand(2, false, false, false, false));
    }

    @Test
    void enemyOpening_staysInTheHistoryAfterMidGameTech() {
        IntelligenceAgency.onStartIntelligenceAgency(null);
        IntelligenceAgency.setEnemyStrat(IntelligenceAgency.EnemyStrats.NinePool);
        assertEquals(IntelligenceAgency.EnemyStrats.NinePool, IntelligenceAgency.getEnemyOpening());

        IntelligenceAgency.setMidGameStrat(IntelligenceAgency.EnemyStrats.LurkerRush);
        IntelligenceAgency.setMidGameStrat(IntelligenceAgency.EnemyStrats.MutaliskRush);
        assertEquals(IntelligenceAgency.EnemyStrats.MutaliskRush, IntelligenceAgency.getEnemyStrat());
        assertEquals(IntelligenceAgency.EnemyStrats.NinePool, IntelligenceAgency.getEnemyOpening());
        IntelligenceAgency.onStartIntelligenceAgency(null);
    }

    @Test
    void shouldMarkHistoricalPooler_usesFullHistoryAndRecentWindow() {
        // Full history >= 50% EarlyPool/NinePool marks naughty even if last 4 games were not EarlyPool
        assertTrue(GameState.shouldMarkHistoricalPooler(
                Arrays.asList("EarlyPool", "NinePool", "EarlyPool", "FastHatch", "Unknown", "MutaliskRush"), false));
        // Below 50% and < 3 recent EarlyPool -> not naughty
        assertFalse(GameState.shouldMarkHistoricalPooler(
                Arrays.asList("EarlyPool", "FastHatch", "FastHatch", "Unknown"), false));
        // 3 of last 4 EarlyPool -> naughty regardless of older macro history
        assertTrue(GameState.shouldMarkHistoricalPooler(
                Arrays.asList("FastHatch", "FastHatch", "FastHatch", "FastHatch", "EarlyPool", "EarlyPool", "Unknown", "EarlyPool"), false));
        // Short history (< 4) keeps previous naughty flag unless 2+ non-pool games observed
        assertTrue(GameState.shouldMarkHistoricalPooler(Collections.singletonList("LurkerRush"), true));
        assertFalse(GameState.shouldMarkHistoricalPooler(Arrays.asList("FastHatch", "Unknown"), true));
        assertTrue(GameState.shouldMarkHistoricalPooler(Arrays.asList("NinePool", "EarlyPool"), false));
        assertFalse(GameState.shouldMarkHistoricalPooler(Arrays.asList("NinePool", "FastHatch"), false));
    }

    @Test
    void greedyZergOpeningGuard_blocksGreedyOpeningsVsFrequentPoolers() {
        assertTrue(StrategyManager.isGreedyZergOpening("14CC"));
        assertTrue(StrategyManager.isGreedyZergOpening("BioGreedyFE"));
        assertTrue(StrategyManager.isGreedyZergOpening("BioMechGreedyFE"));
        assertFalse(StrategyManager.isGreedyZergOpening("FullBio"));
        assertFalse(StrategyManager.isGreedyZergOpening("BioMechFE"));

        assertFalse(StrategyManager.shouldBlockGreedyVsZerg(Arrays.asList("EarlyPool", "EarlyPool")));
        assertTrue(StrategyManager.shouldBlockGreedyVsZerg(Arrays.asList("EarlyPool", "NinePool", "FastHatch")));
        assertFalse(StrategyManager.shouldBlockGreedyVsZerg(Arrays.asList("EarlyPool", "FastHatch", "Unknown", "MutaliskRush")));
    }

    @Test
    void shouldCancelNaturalCCOnRushAbort_onlyWhenUndefendedAndFarFromDone() {
        int total = 1800; // Terran Command Center build time
        int thirtyFivePct = (total * 35) / 100; // 630

        assertFalse(IntelligenceAgency.shouldCancelNaturalCCOnRushAbort(false, false, 1500, total, false));
        assertFalse(IntelligenceAgency.shouldCancelNaturalCCOnRushAbort(true, true, 0, total, false));
        assertFalse(IntelligenceAgency.shouldCancelNaturalCCOnRushAbort(true, false, 1500, total, true));
        assertTrue(IntelligenceAgency.shouldCancelNaturalCCOnRushAbort(true, false, thirtyFivePct + 1, total, false));
        assertFalse(IntelligenceAgency.shouldCancelNaturalCCOnRushAbort(true, false, thirtyFivePct, total, false));
        assertFalse(IntelligenceAgency.shouldCancelNaturalCCOnRushAbort(true, false, 0, 0, false));
    }

    @Test
    void emergencyDefenseDuplicateBarracks_lowersThresholdForBioMechRecovery() {
        MacroManager macro = new MacroManager();
        MacroManager.MacroContext ctx = new MacroManager.MacroContext();
        ctx.stratName = "BioMech";
        ctx.isBioMech = true;
        ctx.isMech = false;
        ctx.raxPerCC = 2;
        ctx.posture = MacroManager.MacroPosture.EMERGENCY_DEFENSE;
        ctx.idleBarracks = 0;
        ctx.pendingBarracks = 0;

        ctx.availMinerals = 175;
        ctx.miningWorkers = 8;
        assertTrue(macro.shouldBuildDuplicateBarracks(ctx, 1, 2));

        ctx.availMinerals = 174;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 1, 2));

        ctx.availMinerals = 175;
        ctx.miningWorkers = 7;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 1, 2));

        ctx.miningWorkers = 8;
        ctx.idleBarracks = 1;
        assertFalse(macro.shouldBuildDuplicateBarracks(ctx, 1, 2));

        // Pure mech keeps higher 250m / 10 SCV gate under emergency defense
        MacroManager.MacroContext mechCtx = new MacroManager.MacroContext();
        mechCtx.stratName = "FullMech";
        mechCtx.isMech = true;
        mechCtx.raxPerCC = 1;
        mechCtx.posture = MacroManager.MacroPosture.EMERGENCY_DEFENSE;
        mechCtx.availMinerals = 175;
        mechCtx.miningWorkers = 8;
        assertFalse(macro.shouldBuildDuplicateBarracks(mechCtx, 1, 2));
        mechCtx.availMinerals = 250;
        mechCtx.miningWorkers = 10;
        assertTrue(macro.shouldBuildDuplicateBarracks(mechCtx, 1, 2));
    }

    @Test
    void isZealotRush_needsTwoGatewaysAndGeyserSeenWithoutGas() {
        assertTrue(IntelligenceAgency.isZealotRush(2300, 2, 5, false, true));
        assertTrue(IntelligenceAgency.isZealotRush(3913, 2, 12, false, true));
        assertFalse(IntelligenceAgency.isZealotRush(2300, 1, 5, false, true));
        assertFalse(IntelligenceAgency.isZealotRush(2300, 2, 5, true, true));
        assertFalse(IntelligenceAgency.isZealotRush(2300, 2, 5, false, false));
        assertFalse(IntelligenceAgency.isZealotRush(2300, 2, 14, false, true));
        assertFalse(IntelligenceAgency.isZealotRush(24 * 171, 2, 5, false, true));
    }

    @Test
    void secondBarracksIsUrgentVsZealotRushOnceFirstIsDone() {
        assertTrue(ChooseBarracks.needsSecondBarracksVsZealotRush(true, 1, 1, 2));
        assertFalse(ChooseBarracks.needsSecondBarracksVsZealotRush(true, 0, 1, 2));
        assertFalse(ChooseBarracks.needsSecondBarracksVsZealotRush(true, 1, 2, 2));
        assertFalse(ChooseBarracks.needsSecondBarracksVsZealotRush(true, 1, 1, 1));
        assertFalse(ChooseBarracks.needsSecondBarracksVsZealotRush(false, 1, 1, 2));
    }

    @Test
    void chooseAcademyAndFullMechExpandGuards_supportPostAbortRecovery() {
        assertFalse(ChooseAcademy.hasBarracksForAcademy("BioMech", 0, 2, 1, 150));
        assertFalse(ChooseAcademy.hasBarracksForAcademy("BioMech", 1, 2, 0, 50));
        assertTrue(ChooseAcademy.hasBarracksForAcademy("BioMech", 1, 2, 1, 0));
        assertTrue(ChooseAcademy.hasBarracksForAcademy("BioMech", 1, 2, 0, 100));
        assertTrue(ChooseAcademy.hasBarracksForAcademy("BioMech", 2, 2, 0, 0));
        assertFalse(ChooseAcademy.hasBarracksForAcademy("FullBio", 1, 2, 1, 150));
        assertTrue(ChooseAcademy.hasBarracksForAcademy("FullBio", 2, 2, 0, 0));

        assertTrue(ChooseExpand.shouldDelayFullMechExpandForSiege("FullMech", false, true, false, true, -10000, 24 * 60 * 4));
        assertFalse(ChooseExpand.shouldDelayFullMechExpandForSiege("FullMech", false, true, true, true, -10000, 24 * 60 * 4));
        assertFalse(ChooseExpand.shouldDelayFullMechExpandForSiege("FullMech", true, false, false, true, -10000, 24 * 60 * 4));
        assertFalse(ChooseExpand.shouldDelayFullMechExpandForSiege("FullMech", false, false, false, false, -10000, 24 * 60 * 4));
        assertFalse(ChooseExpand.shouldDelayFullMechExpandForSiege("FullMech", false, false, false, true, 24 * 150, 24 * 60 * 4));
        assertFalse(ChooseExpand.shouldDelayFullMechExpandForSiege("FullMech", false, false, false, true, -10000, 24 * 60 * 6));
        assertFalse(ChooseExpand.shouldDelayFullMechExpandForSiege("BioMech", false, false, false, true, -10000, 24 * 60 * 4));
    }
}
