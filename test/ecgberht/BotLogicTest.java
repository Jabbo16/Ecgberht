package ecgberht;

import ecgberht.Clustering.Cluster;
import ecgberht.Modules.MacroManager;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.TilePosition;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.UnitType;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

public class BotLogicTest {

    @Test
    void learningManager_tracksStrategyHistoryByMapSizeAndFlags() {
        LearningManager lm = new LearningManager("TestBot", Race.Zerg);
        assertFalse(lm.isNaughty());
        assertFalse(lm.defendHarass());

        lm.setNaughty(true);
        lm.setHarass(true);
        assertTrue(lm.isNaughty());
        assertTrue(lm.defendHarass());

        LearningManager.EnemyInfo info = lm.getEnemyInfo();
        assertEquals("TestBot", info.opponent);
        assertEquals("Zerg", info.race);

        info.updateStrategyOpponentHistory("FullBio", 2, true);
        info.updateStrategyOpponentHistory("FullBio", 2, true);
        info.updateStrategyOpponentHistory("FullBio", 2, false);
        info.updateStrategyOpponentHistory("FullBio", 4, false);
        info.updateStrategyOpponentHistory("FullMech", 2, true);

        assertEquals(3, info.history.size());
        LearningManager.EnemyInfo.StrategyOpponentHistory bio2p = info.history.get(0);
        assertEquals("FullBio", bio2p.strategyName);
        assertEquals(2, bio2p.mapSize);
        assertEquals(2, bio2p.wins);
        assertEquals(1, bio2p.losses);
    }

    @Test
    void configManager_loadsConfigCleanly() {
        ConfigManager.readConfig();
        ConfigManager.Config cfg = ConfigManager.getConfig();
        assertNotNull(cfg);
        assertNotNull(cfg.ecgConfig);
        assertNotNull(cfg.bwapiConfig);
    }

    @Test
    void intelligenceAgency_resetsAndTracksEnemyStratAndStartStrat() {
        IntelligenceAgency.onStartIntelligenceAgency(null);
        assertEquals(IntelligenceAgency.EnemyStrats.Unknown, IntelligenceAgency.getEnemyStrat());
        assertNull(IntelligenceAgency.getStartStrat());

        IntelligenceAgency.setStartStrat("FullBio");
        IntelligenceAgency.setEnemyStrat(IntelligenceAgency.EnemyStrats.FastHatch);
        assertEquals("FullBio", IntelligenceAgency.getStartStrat());
        assertEquals(IntelligenceAgency.EnemyStrats.FastHatch, IntelligenceAgency.getEnemyStrat());
        assertEquals(0, IntelligenceAgency.getNumberEnemyType(UnitType.Zerg_Mutalisk));
        assertEquals(0, IntelligenceAgency.getNumEnemyBases(null));
    }

    @Test
    void intelligenceAgency_firebatCountScalesSensiblyAndNeverOverbuilds() {
        // Fewer than 4 marines -> 0 firebats
        assertEquals(0, IntelligenceAgency.computeDesiredFirebats(20, 3, false));
        // 0 zerglings and no early pool -> 0 firebats (no wasted gas vs pure Hydra/Muta)
        assertEquals(0, IntelligenceAgency.computeDesiredFirebats(0, 12, false));
        // Early pool -> at least 2 when marines allow, capped by marine ratio (marines / 4)
        assertEquals(1, IntelligenceAgency.computeDesiredFirebats(6, 4, true));
        assertEquals(2, IntelligenceAgency.computeDesiredFirebats(6, 10, true));
        // Normal scaling: ~1 per 8 zerglings, bounded by marine ratio and hard cap of 6
        assertEquals(2, IntelligenceAgency.computeDesiredFirebats(16, 12, false));
        assertEquals(3, IntelligenceAgency.computeDesiredFirebats(24, 16, false));
        assertEquals(6, IntelligenceAgency.computeDesiredFirebats(120, 40, false));
    }

    @Test
    void util_raceToStringPositionsAndTileMathWork() {
        assertEquals("Zerg", Util.raceToString(Race.Zerg));
        assertEquals("Terran", Util.raceToString(Race.Terran));
        assertEquals("Protoss", Util.raceToString(Race.Protoss));
        assertEquals("Random", Util.raceToString(Race.Random));
        assertEquals("Random", Util.raceToString(Race.Unknown));

        TilePosition sumTile = Util.sumTilePosition(new TilePosition(3, 4), new TilePosition(7, 6));
        assertEquals(new TilePosition(10, 10), sumTile);

        Position sumPos = Util.sumPosition(new Position(10, 20), new Position(5, -5));
        assertEquals(new Position(15, 15), sumPos);

        MutablePair<Double, Double> sumVec = Util.sumPosition(Arrays.asList(
                new MutablePair<>(1.5, 2.0),
                new MutablePair<>(2.5, -1.0)
        ));
        assertEquals(4.0, sumVec.first, 1e-6);
        assertEquals(1.0, sumVec.second, 1e-6);
    }

    @Test
    void macroManager_strategyClassificationAndDelayTechHelpersWork() {
        MacroManager mm = new MacroManager();
        assertTrue(mm.isFactoryOpeningStrategy("FullMech"));
        assertTrue(mm.isFactoryOpeningStrategy("BioMechFE"));
        assertTrue(mm.isFactoryOpeningStrategy("VultureRush"));
        assertFalse(mm.isFactoryOpeningStrategy("FullBio"));
        assertFalse(mm.isFactoryOpeningStrategy("ProxyBBS"));

        assertTrue(mm.isAirOpeningStrategy("TwoPortWraith"));
        assertTrue(mm.isAirOpeningStrategy("PlasmaWraithHell"));
        assertFalse(mm.isAirOpeningStrategy("FullMech"));

        MacroManager.MacroContext ctx = new MacroManager.MacroContext();
        ctx.posture = MacroManager.MacroPosture.EMERGENCY_DEFENSE;
        ctx.availMinerals = 200;
        assertTrue(mm.shouldDelayNonEssentialTech(ctx));
        ctx.availMinerals = 400;
        assertFalse(mm.shouldDelayNonEssentialTech(ctx));
    }

    @Test
    void cluster_handlesEmptyClusterAndEquality() {
        Cluster c1 = new Cluster();
        c1.modeX = 100.0;
        c1.modeY = 200.0;
        Cluster c2 = new Cluster();
        c2.modeX = 100.0;
        c2.modeY = 200.0;

        assertEquals(c1, c2);
        assertEquals(c1.hashCode(), c2.hashCode());
        assertArrayEquals(new double[]{100.0, 200.0}, c1.mode(), 1e-6);
    }
}
