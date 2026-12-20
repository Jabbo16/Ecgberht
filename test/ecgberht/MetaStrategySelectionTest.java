package ecgberht;

import ecgberht.Util.MutablePair;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.type.Race;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class MetaStrategySelectionTest {

    private static LearningManager.EnemyHistory.EnemyGame game(String strategy, boolean win) {
        return new LearningManager.EnemyHistory.EnemyGame(
                "Opponent", Race.Zerg, win, strategy, "Fighting Spirit", IntelligenceAgency.EnemyStrats.Unknown);
    }

    private static LearningManager.EnemyHistory.EnemyGame game(
            Race race, String strategy, boolean win, IntelligenceAgency.EnemyStrats enemyStrat) {
        return new LearningManager.EnemyHistory.EnemyGame(
                "Opponent", race, win, strategy, "Fighting Spirit", enemyStrat);
    }

    @Test
    void activeMetaRosters_containProMetaAndExcludeCheeseAnd14CCVsZerg() {
        List<String> zerg = StrategyManager.getActiveMetaRoster(Race.Zerg);
        assertEquals(Arrays.asList("OneRaxFE", "TwoRaxAcademy", "BioMechFE", "TwoPortWraith"), zerg);
        assertFalse(zerg.contains("14CC"));

        List<String> terran = StrategyManager.getActiveMetaRoster(Race.Terran);
        assertEquals(Arrays.asList("OneFacFE", "TwoFacVultureTank", "OneOneOne", "14CC"), terran);

        List<String> protoss = StrategyManager.getActiveMetaRoster(Race.Protoss);
        assertEquals(Arrays.asList("SiegeExpand", "TwoFacVultureTank", "14CC", "OneOneOne"), protoss);

        List<String> unknown = StrategyManager.getActiveMetaRoster(Race.Unknown);
        assertEquals(Arrays.asList("TwoRaxAcademy", "OneFacFE"), unknown);
        assertEquals(unknown, StrategyManager.getActiveMetaRoster(null));

        for (List<String> roster : Arrays.asList(zerg, terran, protoss, unknown)) {
            assertFalse(roster.contains("ProxyEightRax"));
            assertFalse(roster.contains("ProxyBBS"));
            assertFalse(roster.contains("JoyORush"));
        }
    }

    @Test
    void enemyGame_publicConstructorAndGettersWorkCleanly() {
        LearningManager.EnemyHistory.EnemyGame winGame = game(
                Race.Protoss, "SiegeExpand", true, IntelligenceAgency.EnemyStrats.ZealotRush);
        assertEquals("SiegeExpand", winGame.getStrategy());
        assertEquals("Win", winGame.getOutcome());
        assertTrue(winGame.isWin());
        assertEquals("ZealotRush", winGame.getOpponentStrategy());
        assertEquals("Fighting Spirit", winGame.getMapName());

        LearningManager.EnemyHistory.EnemyGame lossGame = game(
                Race.Zerg, "OneRaxFE", false, IntelligenceAgency.EnemyStrats.EarlyPool);
        assertEquals("Lose", lossGame.getOutcome());
        assertFalse(lossGame.isWin());
    }

    @Test
    void recencyDecay_breaksStaleLegacyLockInAfterRecentLosses() {
        // 900 legacy wins + 8 recent losses: legacy prior is capped at 4.0, so 8 recent losses drop effective WR well below 0.50
        List<LearningManager.EnemyHistory.EnemyGame> eightLosses = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            eightLosses.add(game("TwoPortWraith", false));
        }
        StrategyManager.EffectiveStats stats8 = StrategyManager.computeEffectiveStats("TwoPortWraith", eightLosses, 900, 8);
        double effWR8 = stats8.effWins / (stats8.effWins + stats8.effLosses);
        assertTrue(effWR8 < 0.45, "Expected 8 recent losses to break 900-win lock-in, got effWR=" + effWR8);

        // With 16 recent losses against 900 legacy wins, effective WR drops below 0.35
        List<LearningManager.EnemyHistory.EnemyGame> sixteenLosses = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            sixteenLosses.add(game("TwoPortWraith", false));
        }
        StrategyManager.EffectiveStats stats16 = StrategyManager.computeEffectiveStats("TwoPortWraith", sixteenLosses, 900, 16);
        double effWR16 = stats16.effWins / (stats16.effWins + stats16.effLosses);
        assertTrue(effWR16 < 0.35, "Expected 16 recent losses to yield effWR < 0.35, got " + effWR16);

        // Even with only 1-8 recent losses after 900 wins, other meta openings beat it immediately (no stale lock-in)
        Map<String, MutablePair<Integer, Integer>> agg = new HashMap<>();
        agg.put("TwoPortWraith", new MutablePair<>(900, 8));
        String chosenVsUnplayed = StrategyManager.selectBestStrategyName(
                StrategyManager.getActiveMetaRoster(Race.Zerg), agg, eightLosses, Race.Zerg, 4, false, 0.7);
        assertNotEquals("TwoPortWraith", chosenVsUnplayed);

        // Even 1 recent loss after 900 wins loses to unexplored meta openings (0.85 baseline > ~0.80)
        List<LearningManager.EnemyHistory.EnemyGame> oneLoss = Collections.singletonList(game("TwoPortWraith", false));
        Map<String, MutablePair<Integer, Integer>> aggOne = new HashMap<>();
        aggOne.put("TwoPortWraith", new MutablePair<>(900, 1));
        String chosenAfterOneLoss = StrategyManager.selectBestStrategyName(
                StrategyManager.getActiveMetaRoster(Race.Zerg), aggOne, oneLoss, Race.Zerg, 4, false, 0.7);
        assertNotEquals("TwoPortWraith", chosenAfterOneLoss);
    }

    @Test
    void strongRecentRecord_beatsStrugglingOpeningAndDropsAfterFiveLosses() {
        List<LearningManager.EnemyHistory.EnemyGame> history = new ArrayList<>();
        Map<String, MutablePair<Integer, Integer>> agg = new HashMap<>();

        // TwoRaxAcademy: 6-1 recent (oldest is loss, 6 newer wins)
        history.add(game("TwoRaxAcademy", false));
        for (int i = 0; i < 6; i++) history.add(game("TwoRaxAcademy", true));
        agg.put("TwoRaxAcademy", new MutablePair<>(6, 1));

        // BioMechFE: struggling 1-5
        history.add(game("BioMechFE", true));
        for (int i = 0; i < 5; i++) history.add(game("BioMechFE", false));
        agg.put("BioMechFE", new MutablePair<>(1, 5));

        // Give OneRaxFE and TwoPortWraith mediocre records so comparison is between TwoRaxAcademy and BioMechFE
        for (int i = 0; i < 3; i++) {
            history.add(game("OneRaxFE", false));
            history.add(game("TwoPortWraith", false));
        }
        agg.put("OneRaxFE", new MutablePair<>(0, 3));
        agg.put("TwoPortWraith", new MutablePair<>(0, 3));

        String bestBeforeSlump = StrategyManager.selectBestStrategyName(
                StrategyManager.getActiveMetaRoster(Race.Zerg), agg, history, Race.Zerg, 4, false, 0.7);
        assertEquals("TwoRaxAcademy", bestBeforeSlump);

        // Now add 5 straight losses to TwoRaxAcademy and give OneRaxFE a solid 5-1 recent record
        for (int i = 0; i < 5; i++) {
            history.add(game("TwoRaxAcademy", false));
        }
        agg.put("TwoRaxAcademy", new MutablePair<>(6, 6));

        history.add(game("OneRaxFE", false));
        for (int i = 0; i < 5; i++) history.add(game("OneRaxFE", true));
        agg.put("OneRaxFE", new MutablePair<>(5, 4));

        String bestAfterSlump = StrategyManager.selectBestStrategyName(
                StrategyManager.getActiveMetaRoster(Race.Zerg), agg, history, Race.Zerg, 4, false, 0.7);
        assertEquals("OneRaxFE", bestAfterSlump);
    }

    @Test
    void frequentPoolerGuard_blocksOneRaxFEAnd14CCVsZerg() {
        assertTrue(StrategyManager.isGreedyZergOpening("14CC"));
        assertTrue(StrategyManager.isGreedyZergOpening("OneRaxFE"));
        assertTrue(StrategyManager.isGreedyZergOpening("BioGreedyFE"));
        assertFalse(StrategyManager.isGreedyZergOpening("TwoRaxAcademy"));
        assertFalse(StrategyManager.isGreedyZergOpening("BioMechFE"));

        List<LearningManager.EnemyHistory.EnemyGame> history = new ArrayList<>();
        Map<String, MutablePair<Integer, Integer>> agg = new HashMap<>();
        for (int i = 0; i < 10; i++) {
            history.add(game(Race.Zerg, "OneRaxFE", true, IntelligenceAgency.EnemyStrats.EarlyPool));
        }
        agg.put("OneRaxFE", new MutablePair<>(10, 0));

        // Even with 10-0 on OneRaxFE, guard forces TwoRaxAcademy / BioMechFE selection
        List<String> rosterWith14CC = Arrays.asList("OneRaxFE", "14CC", "TwoRaxAcademy", "BioMechFE");
        String chosen = StrategyManager.selectBestStrategyName(
                rosterWith14CC, agg, history, Race.Zerg, 4, true, 0.7);
        assertTrue("TwoRaxAcademy".equals(chosen) || "BioMechFE".equals(chosen),
                "Expected TwoRaxAcademy or BioMechFE when greedy openings blocked, got " + chosen);
    }

    @Test
    void chooseLurkerTransitionTarget_selectsBioMechFEOrBioMechAppropriately() {
        assertEquals("BioMechFE", StrategyManager.chooseLurkerTransitionTarget("OneRaxFE", 1, 24 * 120));
        assertEquals("BioMechFE", StrategyManager.chooseLurkerTransitionTarget("TwoRaxAcademy", 1, 24 * 120));
        assertEquals("BioMechFE", StrategyManager.chooseLurkerTransitionTarget("BioGreedyFE", 1, 24 * 120));
        assertEquals("BioMechFE", StrategyManager.chooseLurkerTransitionTarget("FullBio", 2, 24 * 120));
        assertEquals("BioMechFE", StrategyManager.chooseLurkerTransitionTarget("FullBio", 1, 24 * 60 * 4));
        assertEquals("BioMech", StrategyManager.chooseLurkerTransitionTarget("FullBio", 1, 24 * 60 * 3));
    }

    @Test
    void createMidgameStrategy_resolvesCoreMidgameStrategiesAndReturnsNullForUnknown() {
        List<String> expected = Arrays.asList(
                "FullMech", "BioGreedyFE", "BioMechFE", "FullBioFE",
                "FullBio", "BioMech", "MechGreedyFE", "BioMechGreedyFE");
        for (String name : expected) {
            Strategy s = StrategyManager.createMidgameStrategy(name);
            assertNotNull(s, "Expected non-null strategy for " + name);
            assertEquals(name, s.name);
        }
        assertNull(StrategyManager.createMidgameStrategy("UnknownStrat"));
        assertNull(StrategyManager.createMidgameStrategy(null));
    }

    @Test
    void shouldTransitionBioToBioMechForLurkers_allowsNewBioOpeningsWhenTechReady() {
        assertTrue(StrategyManager.shouldTransitionBioToBioMechForLurkers("OneRaxFE", Race.Zerg, true, 1, 2));
        assertTrue(StrategyManager.shouldTransitionBioToBioMechForLurkers("TwoRaxAcademy", Race.Zerg, true, 1, 2));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("OneRaxFE", Race.Zerg, true, 0, 2));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("TwoRaxAcademy", Race.Zerg, true, 1, 1));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("TwoRaxAcademy", Race.Terran, true, 1, 2));
        assertFalse(StrategyManager.shouldTransitionBioToBioMechForLurkers("OneRaxFE", Race.Zerg, false, 1, 2));
    }

    @Test
    void fastCCMapSize4Bonus_appliesInTvPAndTvTOnlyNotTvZ() {
        // Equal 2-2 records so base decayed UCB scores tie exactly
        List<LearningManager.EnemyHistory.EnemyGame> history = new ArrayList<>();
        Map<String, MutablePair<Integer, Integer>> agg = new HashMap<>();
        for (String name : Arrays.asList("OneFacFE", "SiegeExpand", "TwoRaxAcademy", "14CC")) {
            history.add(game(name, true));
            history.add(game(name, false));
            history.add(game(name, true));
            history.add(game(name, false));
            agg.put(name, new MutablePair<>(2, 2));
        }

        // TvT on 4-player map -> 14CC wins tie via +0.03 bonus
        String tvt4 = StrategyManager.selectBestStrategyName(
                Arrays.asList("OneFacFE", "14CC"), agg, history, Race.Terran, 4, false, 0.7);
        assertEquals("14CC", tvt4);

        // TvT on 2-player map -> no bonus, first candidate wins tie
        String tvt2 = StrategyManager.selectBestStrategyName(
                Arrays.asList("OneFacFE", "14CC"), agg, history, Race.Terran, 2, false, 0.7);
        assertEquals("OneFacFE", tvt2);

        // TvP on 4-player map -> 14CC wins tie via +0.03 bonus
        String tvp4 = StrategyManager.selectBestStrategyName(
                Arrays.asList("SiegeExpand", "14CC"), agg, history, Race.Protoss, 4, false, 0.7);
        assertEquals("14CC", tvp4);

        // TvZ on 4-player map -> NO +0.03 bonus for 14CC even if unblocked
        String tvz4 = StrategyManager.selectBestStrategyName(
                Arrays.asList("TwoRaxAcademy", "14CC"), agg, history, Race.Zerg, 4, false, 0.7);
        assertEquals("TwoRaxAcademy", tvz4);
    }
}
