package ecgberht;

import ecgberht.Modules.EconomyManager;
import ecgberht.Strategies.*;
import ecgberht.Util.MutablePair;
import ecgberht.Util.Util;
import org.junit.jupiter.api.Test;
import org.openbw.bwapi4j.Position;
import org.openbw.bwapi4j.type.Race;
import org.openbw.bwapi4j.type.TechType;
import org.openbw.bwapi4j.type.UnitType;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class StrategiesAndEconomyTest {

    @Test
    void allStrategies_haveValidConfigurationAndNoExcessiveDuplicateRatios() {
        List<Strategy> all = Arrays.asList(
                new FullBio(), new FullBioFE(), new BioGreedyFE(),
                new BioMech(), new BioMechFE(), new BioMechGreedyFE(),
                new FullMech(), new MechGreedyFE(), new FastCC(),
                new TwoPortWraith(), new VultureRush(), new JoyORush(),
                new TheNitekat(), new ProxyBBS(), new ProxyEightRax(),
                new PlasmaWraithHell(),
                new OneRaxFE(), new TwoRaxAcademy(), new SiegeExpand(),
                new TwoFacVultureTank(), new OneFacFE(), new OneOneOne()
        );

        for (Strategy s : all) {
            assertNotNull(s.name);
            assertFalse(s.name.isEmpty(), "Strategy name must not be empty");
            assertFalse(s.trainUnits.isEmpty(), s.name + " must train at least one unit type");
            assertTrue(s.raxPerCC >= 1 && s.raxPerCC <= 3, s.name + " raxPerCC out of healthy BW range");
            assertTrue(s.facPerCC >= 0 && s.facPerCC <= 2, s.name + " facPerCC out of healthy BW range");
            assertTrue(s.portPerCC >= 0 && s.portPerCC <= 2, s.name + " portPerCC out of healthy BW range");
            assertTrue(s.armyForAttack >= 0, s.name + " armyForAttack must be non-negative");
        }
    }

    @Test
    void mechStrategies_avoidStarportPerCCSpamAndKeepRealisticFactoryCounts() {
        FullMech fullMech = new FullMech();
        assertEquals(0, fullMech.portPerCC, "FullMech should build 1 Starport total, not 1 per CC");
        assertEquals(2, fullMech.facPerCC);
        assertEquals(2, fullMech.numFacForPort);
        assertTrue(fullMech.techToResearch.contains(TechType.Tank_Siege_Mode));

        MechGreedyFE mechFE = new MechGreedyFE();
        assertEquals(0, mechFE.portPerCC, "MechGreedyFE should build 1 Starport total, not 1 per CC");
        assertEquals(2, mechFE.facPerCC);

        VultureRush vultureRush = new VultureRush();
        assertEquals(2, vultureRush.facPerCC, "VultureRush on 1 base should be 2-Fac Vulture, not 3-Fac");
        assertTrue(vultureRush.trainUnits.contains(UnitType.Terran_Vulture));
    }

    @Test
    void proxyAndFastExpandStrategies_keepIdentityFlags() {
        assertTrue(new ProxyBBS().proxy);
        assertEquals(2, new ProxyBBS().raxPerCC);
        assertTrue(new ProxyEightRax().proxy);
        assertEquals(1, new ProxyEightRax().raxPerCC);
        assertEquals("14CC", new FastCC().name);
        assertEquals(0, new BioGreedyFE().armyForExpand);
        assertEquals(2, new TwoPortWraith().portPerCC);
    }

    @Test
    void proMetaOpenings_haveValidOpeningPlansTransitionsAndArchetypeFlags() {
        OneRaxFE oneRaxFE = new OneRaxFE();
        TwoRaxAcademy twoRaxAcademy = new TwoRaxAcademy();
        SiegeExpand siegeExpand = new SiegeExpand();
        TwoFacVultureTank twoFacVultureTank = new TwoFacVultureTank();
        OneFacFE oneFacFE = new OneFacFE();
        OneOneOne oneOneOne = new OneOneOne();

        FastCC fastCC = new FastCC();
        BioMechFE bioMechFE = new BioMechFE();
        TwoPortWraith twoPortWraith = new TwoPortWraith();

        for (Strategy s : Arrays.asList(oneRaxFE, twoRaxAcademy, siegeExpand, twoFacVultureTank,
                oneFacFE, oneOneOne, fastCC, bioMechFE, twoPortWraith)) {
            assertNotNull(s.getOpeningPlan(), s.name + " should return a non-null OpeningPlan");
            assertEquals(s.name, s.getOpeningPlan().openingId);
            assertFalse(s.getOpeningPlan().steps.isEmpty());
        }

        // Default null OpeningPlan and midgame target for legacy non-opening strategies
        assertNull(new FullBio().getOpeningPlan());
        assertNull(new FullBio().getMidgameTransitionName(Race.Zerg));

        // Midgame transitions
        assertEquals("BioGreedyFE", oneRaxFE.getMidgameTransitionName(Race.Protoss));
        assertEquals("BioGreedyFE", oneRaxFE.getMidgameTransitionName(Race.Zerg));
        assertEquals("FullBioFE", twoRaxAcademy.getMidgameTransitionName(Race.Zerg));
        assertEquals("BioMechFE", twoRaxAcademy.getMidgameTransitionName(Race.Protoss));
        assertEquals("BioMechFE", twoRaxAcademy.getMidgameTransitionName(Race.Terran));
        assertEquals("FullMech", siegeExpand.getMidgameTransitionName(Race.Terran));
        assertEquals("FullMech", twoFacVultureTank.getMidgameTransitionName(Race.Protoss));
        assertEquals("BioMechFE", oneFacFE.getMidgameTransitionName(Race.Zerg));
        assertEquals("FullMech", oneFacFE.getMidgameTransitionName(Race.Protoss));
        assertEquals("FullMech", oneFacFE.getMidgameTransitionName(Race.Terran));
        assertEquals("FullMech", oneOneOne.getMidgameTransitionName(Race.Terran));

        // Archetype flags: isFastExpandOpening()
        assertTrue(oneRaxFE.isFastExpandOpening());
        assertTrue(siegeExpand.isFastExpandOpening());
        assertTrue(oneFacFE.isFastExpandOpening());
        assertTrue(fastCC.isFastExpandOpening());
        assertTrue(bioMechFE.isFastExpandOpening());
        assertFalse(twoRaxAcademy.isFastExpandOpening());
        assertFalse(twoFacVultureTank.isFastExpandOpening());
        assertFalse(oneOneOne.isFastExpandOpening());

        // Archetype flags: isMechStrategy()
        assertTrue(new FullMech().isMechStrategy());
        assertTrue(new MechGreedyFE().isMechStrategy());
        assertTrue(siegeExpand.isMechStrategy());
        assertTrue(twoFacVultureTank.isMechStrategy());
        assertTrue(oneFacFE.isMechStrategy());
        assertTrue(oneOneOne.isMechStrategy());
        assertFalse(oneRaxFE.isMechStrategy());
        assertFalse(twoRaxAcademy.isMechStrategy());
        assertFalse(bioMechFE.isMechStrategy());
    }

    @Test
    void economyManager_tracksAndResetsIntraFrameSpendCorrectly() {
        EconomyManager eco = new EconomyManager();
        assertEquals(0, eco.frameSpentMinerals);
        assertEquals(0, eco.frameSpentGas);

        eco.recordFrameSpend(50, 0);
        eco.recordFrameSpend(150, 100);
        eco.recordFrameSpend(-10, -5); // ignores negative values
        assertEquals(200, eco.frameSpentMinerals);
        assertEquals(100, eco.frameSpentGas);

        eco.resetFrameSpend();
        assertEquals(0, eco.frameSpentMinerals);
        assertEquals(0, eco.frameSpentGas);
    }

    @Test
    void supplyMan_initializesCorrectSupplyForTerranAndOtherRaces() {
        SupplyMan terran = new SupplyMan(Race.Terran);
        assertEquals(8, terran.getSupplyUsed());
        assertEquals(20, terran.getSupplyTotal());
        assertEquals(12, terran.getSupplyLeft());

        SupplyMan protoss = new SupplyMan(Race.Protoss);
        assertEquals(18, protoss.getSupplyTotal());
        assertEquals(10, protoss.getSupplyLeft());
    }

    @Test
    void util_geometryAndPairHelpersWorkCorrectly() {
        assertEquals(0.0, Util.broodWarDistance(new Position(100, 100), new Position(100, 100)), 1e-6);
        assertEquals(0.0, Util.broodWarDistance(new double[]{50, 50}, new double[]{50, 50}), 1e-6);
        double diag = Util.broodWarDistance(new Position(0, 0), new Position(300, 400));
        assertTrue(diag > 450 && diag < 550, "Brood War distance approximation should be close to 500");

        Position center = Util.getUnitCenterPosition(new Position(32, 64), UnitType.Terran_Barracks);
        assertEquals(32 + UnitType.Terran_Barracks.tileWidth() * 16, center.getX());
        assertEquals(64 + UnitType.Terran_Barracks.tileHeight() * 16, center.getY());

        MutablePair<Integer, Integer> p1 = new MutablePair<>(10, 20);
        MutablePair<Integer, Integer> p2 = new MutablePair<>(10, 20);
        MutablePair<Integer, Integer> p3 = new MutablePair<>(10, 21);
        assertEquals(p1, p2);
        assertNotEquals(p1, p3);
    }
}
