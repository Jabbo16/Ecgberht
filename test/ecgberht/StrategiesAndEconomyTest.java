package ecgberht;

import ecgberht.BehaviourTrees.Build.ChooseArmory;
import ecgberht.BehaviourTrees.Build.ChooseExpand;
import ecgberht.BehaviourTrees.Build.ChooseFactory;
import ecgberht.BehaviourTrees.Build.ChoosePort;
import ecgberht.BehaviourTrees.Build.ChooseScience;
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

        // Only these place the Command Center before the Factory, so only these wall the natural
        assertTrue(fastCC.expandsBeforeFactory());
        assertTrue(oneRaxFE.expandsBeforeFactory());
        assertFalse(oneFacFE.expandsBeforeFactory());
        assertFalse(siegeExpand.expandsBeforeFactory());
        assertFalse(bioMechFE.expandsBeforeFactory());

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

    @Test
    void oneBaseTechLockBreakers_starportScienceFactoryAndArmoryWorkUnderContainment() {
        // ChoosePort: 1-base Starport allowed on urgent cloak/air threat or late-game gas surplus, never if Starport exists
        assertFalse(ChoosePort.shouldAllowOneBaseStarport(1, true, 24 * 60 * 10, 500));
        assertTrue(ChoosePort.shouldAllowOneBaseStarport(0, true, 24 * 60 * 3, 100));
        assertTrue(ChoosePort.shouldAllowOneBaseStarport(0, false, 24 * 60 * 8, 250));
        assertFalse(ChoosePort.shouldAllowOneBaseStarport(0, false, 24 * 60 * 8 - 1, 300));
        assertFalse(ChoosePort.shouldAllowOneBaseStarport(0, false, 24 * 60 * 8, 249));

        // ChooseScience: gas-aware urgent Science Facility unblocks 1-base contained player
        assertFalse(ChooseScience.shouldAllowUrgentScienceFacility(false, false, 400, 300, 15));
        assertTrue(ChooseScience.shouldAllowUrgentScienceFacility(true, false, 150, 150, 4));
        assertTrue(ChooseScience.shouldAllowUrgentScienceFacility(true, true, 200, 200, 8));
        assertTrue(ChooseScience.shouldAllowUrgentScienceFacility(true, true, 350, 250, 3));
        assertFalse(ChooseScience.shouldAllowUrgentScienceFacility(true, true, 200, 120, 8));
        assertFalse(ChooseScience.shouldAllowUrgentScienceFacility(true, true, 250, 250, 4));

        // ChooseFactory: urgent Factory for BioMech vs Lurkers and FullBio/FullBioFE vs Spire/Mutas/Lurkers
        assertFalse(ChooseFactory.shouldBuildUrgentTechFactory("FullBio", 1, 1, true, true, 300));
        assertFalse(ChooseFactory.shouldBuildUrgentTechFactory("FullBio", 0, 0, true, true, 300));
        assertTrue(ChooseFactory.shouldBuildUrgentTechFactory("BioMech", 0, 1, true, false, 50));
        assertFalse(ChooseFactory.shouldBuildUrgentTechFactory("BioMechFE", 0, 1, false, true, 250));
        assertTrue(ChooseFactory.shouldBuildUrgentTechFactory("FullBio", 0, 1, false, true, 200));
        assertFalse(ChooseFactory.shouldBuildUrgentTechFactory("FullBio", 0, 1, false, true, 199));
        assertTrue(ChooseFactory.shouldBuildUrgentTechFactory("FullBioFE", 0, 1, true, false, 150));
        assertFalse(ChooseFactory.shouldBuildUrgentTechFactory("FullBioFE", 0, 1, true, false, 149));

        // ChooseArmory: BioMech defers before Siege/Tank unless 3+ Mutalisks; otherwise 1 Factory + 0 Armory allows urgent air Armory
        assertFalse(ChooseArmory.needsUrgentAirArmory(true, 1, 0, true, false, 2));
        assertTrue(ChooseArmory.needsUrgentAirArmory(true, 1, 0, true, false, 3));
        assertTrue(ChooseArmory.needsUrgentAirArmory(true, 1, 0, true, true, 0));
        assertTrue(ChooseArmory.needsUrgentAirArmory(true, 1, 0, false, false, 0));
        assertFalse(ChooseArmory.needsUrgentAirArmory(true, 0, 0, false, false, 5));
        assertFalse(ChooseArmory.needsUrgentAirArmory(true, 1, 1, false, false, 5));
    }

    @Test
    void twoRaxFastExpandAndTwoBaseMineralSurplusLowGasExpand_breakStallsCleanly() {
        // FullBioFE / BioMechFE accelerate natural once 2 Barracks exist and >=04:15 or army >= 6
        assertTrue(ChooseExpand.shouldFastExpandTwoRaxFE("FullBioFE", 2, 24 * 255, 2));
        assertTrue(ChooseExpand.shouldFastExpandTwoRaxFE("BioMechFE", 2, 24 * 180, 6));
        assertFalse(ChooseExpand.shouldFastExpandTwoRaxFE("FullBioFE", 1, 24 * 300, 10));
        assertFalse(ChooseExpand.shouldFastExpandTwoRaxFE("FullBioFE", 2, 24 * 200, 5));
        assertFalse(ChooseExpand.shouldFastExpandTwoRaxFE("FullBio", 2, 24 * 300, 10));

        // 2-base mineral surplus / dry-gas deadlock breaker (e.g. 42 SCVs, >800m, 0 gas)
        assertFalse(ChooseExpand.shouldExpandOnMineralSurplusAndLowGas(1, 900, 0, false, 12));
        assertFalse(ChooseExpand.shouldExpandOnMineralSurplusAndLowGas(2, 900, 0, true, 12));
        assertTrue(ChooseExpand.shouldExpandOnMineralSurplusAndLowGas(2, 800, 120, false, 6));
        assertFalse(ChooseExpand.shouldExpandOnMineralSurplusAndLowGas(2, 800, 120, false, 5));
        assertFalse(ChooseExpand.shouldExpandOnMineralSurplusAndLowGas(2, 800, 121, false, 12));
        assertTrue(ChooseExpand.shouldExpandOnMineralSurplusAndLowGas(2, 1000, 300, false, 2));
    }
}
