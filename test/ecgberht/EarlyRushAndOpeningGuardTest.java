package ecgberht;

import ecgberht.BehaviourTrees.Build.ChooseBarracks;
import ecgberht.BehaviourTrees.Build.ChooseExpand;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.Race;

import java.util.Arrays;
import java.util.Collections;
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
}
